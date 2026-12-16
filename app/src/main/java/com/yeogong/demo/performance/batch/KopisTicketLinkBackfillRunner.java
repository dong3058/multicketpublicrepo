package com.yeogong.demo.performance.batch;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.yeogong.demo.performance.dto.KopisDetailItem;
import com.yeogong.demo.performance.dto.KopisDetailResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 예매처 링크가 단일 문자열(ticket_link)에서 배열(ticket_links)로 바뀌면서, KOPIS 공연 전부의 예매처 목록을
 * KOPIS 상세 조회로 다시 채우는 일회성 백필.
 *
 * <p>096 changelog가 KOPIS 공연 전부(종료 여부 무관)의 ticket_links를 NULL로 비워 두고, 이 러너가 NULL인
 * 행을 골라 상세 API(/pblprfr/{kopisId})의 relates를 {@link KopisTicketLinkPolicy}로 정리해 채운다. NULL은
 * "아직 백필 전"이라는 표시일 뿐이라, 채운 행은 다음 기동부터 대상에서 빠진다. 창작자 공연은 changelog가
 * 기존 단일 링크를 배열로 옮겨 이 대상이 아니다.</p>
 *
 * <ul>
 *   <li>상세 응답이 비어 있으면 빈 배열로 채운다(KOPIS에서 내려간 공연 — 다시 시도해도 같다).</li>
 *   <li>상세 조회가 실패하면 NULL로 둬서 다음 기동 때 다시 시도한다. 그 사이 KOPIS 수집이 이 공연을
 *       다시 수집하면 상세 단계가 채워 대상에서 빠진다.</li>
 *   <li>UPDATE는 ticket_links IS NULL 조건을 걸어, 백필 도중 KOPIS 수집이 먼저 채운 값을 덮지 않는다.</li>
 * </ul>
 *
 * <p>KOPIS 호출은 배치와 같은 {@link KopisApiRateLimiter}(초당 1건)를 공유해 대상이 많으면 오래 걸린다 —
 * 기동을 막지 않도록 대상 조회만 기동 중에 하고 실제 채우기는 별도 스레드에서 한다. 대상이 없으면 조회
 * 한 번으로 끝나므로, 백필이 끝난 뒤에는 기동마다 비용이 거의 없다.</p>
 *
 * <p>이미 ticket_links가 채워진 KOPIS 공연도 대상이다 — {@link KopisTicketLinkPolicy}의 제외 목록이
 * 나중에 늘어나면(예: gongki.com, clipservice.co.kr 추가) 과거에 저장된 배열에는 새로 제외된 링크가
 * 그대로 남아 있기 때문이다. 이 정리는 KOPIS를 다시 조회하지 않고 저장된 배열에서
 * {@link KopisTicketLinkPolicy#removeExcluded(List)}로 걸러내기만 하므로 API 레이트리밋과 무관하게
 * 기동 스레드에서 바로 처리한다.</p>
 */
@Slf4j
@Component
@Order(4)
@RequiredArgsConstructor
public class KopisTicketLinkBackfillRunner implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;
    private final RestTemplate restTemplate;
    private final KopisApiRateLimiter kopisApiRateLimiter;
    private final XmlMapper xmlMapper = XmlMapper.builder().build();
    // 테스트에서 동기 실행으로 바꿔 끼울 수 있도록 필드로 둔다.
    private Executor executor = task -> Thread.ofVirtual().name("kopis-ticket-link-backfill").start(task);

    @Value("${kopis.key}")
    private String serviceKey;

    @Value("${kopis.base-url}")
    private String baseUrl;

    @Override
    public void run(ApplicationArguments args) {
        // 서버마다 붙은 DB가 다를 수 있어 어느 DB를 대상으로 돌았는지 함께 남긴다.
        String database = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        int cleaned = removeExcludedFromSavedLinks(database);

        List<Target> targets = jdbcTemplate.query(
                "SELECT id, kopis_id FROM performance WHERE kopis_id IS NOT NULL AND ticket_links IS NULL ORDER BY id",
                (rs, i) -> new Target(rs.getLong("id"), rs.getString("kopis_id")));
        log.info("KOPIS 예매처 링크 기동 점검 완료: db={}, 제외 도메인 정리 {}건, 백필 대상 {}건",
                database, cleaned, targets.size());
        if (targets.isEmpty()) return;

        executor.execute(() -> backfill(targets));
    }

    /**
     * 이미 ticket_links가 채워진 KOPIS 공연에서 제외 목록에 새로 걸린 링크만 로컬에서 걷어낸다.
     * KOPIS 재조회가 없어 레이트리밋과 무관하므로 기동 스레드에서 바로 처리한다.
     */
    private int removeExcludedFromSavedLinks(String database) {
        List<SavedLinks> rows = jdbcTemplate.query(
                "SELECT id, ticket_links FROM performance WHERE kopis_id IS NOT NULL AND ticket_links IS NOT NULL ORDER BY id",
                (rs, i) -> {
                    Array array = rs.getArray("ticket_links");
                    String[] links = array == null ? new String[0] : (String[]) array.getArray();
                    return new SavedLinks(rs.getLong("id"), List.of(links));
                });

        int cleaned = 0;
        for (SavedLinks row : rows) {
            List<String> filtered = KopisTicketLinkPolicy.removeExcluded(row.links());
            if (filtered.size() == row.links().size()) continue;
            String[] values = filtered.toArray(new String[0]);
            jdbcTemplate.update(
                    "UPDATE performance SET ticket_links = ? WHERE id = ?",
                    ps -> {
                        ps.setArray(1, ps.getConnection().createArrayOf("text", values));
                        ps.setLong(2, row.id());
                    });
            log.info("KOPIS 예매처 제외 도메인 정리: performanceId={}, {}개 → {}개",
                    row.id(), row.links().size(), filtered.size());
            cleaned++;
        }
        log.info("저장된 KOPIS 예매처 링크 점검: db={}, 점검 {}건 중 {}건 정리", database, rows.size(), cleaned);
        return cleaned;
    }

    private void backfill(List<Target> targets) {
        log.info("KOPIS 예매처 링크 백필 시작: {}건", targets.size());
        int filled = 0;
        for (Target target : targets) {
            List<String> links;
            try {
                links = fetchTicketLinks(target.kopisId());
            } catch (Exception e) {
                log.warn("KOPIS 예매처 링크 백필 중 상세 조회 실패 — 다음 기동 때 다시 시도한다. performanceId={}, kopisId={}",
                        target.id(), target.kopisId(), e);
                continue;
            }
            String[] values = links.toArray(new String[0]);
            filled += jdbcTemplate.update(
                    "UPDATE performance SET ticket_links = ? WHERE id = ? AND ticket_links IS NULL",
                    ps -> {
                        ps.setArray(1, ps.getConnection().createArrayOf("text", values));
                        ps.setLong(2, target.id());
                    });
        }
        log.info("KOPIS 예매처 링크 백필 완료: 대상 {}건 중 {}건 채움", targets.size(), filled);
    }

    private List<String> fetchTicketLinks(String kopisId) throws Exception {
        kopisApiRateLimiter.acquire();
        String url = UriComponentsBuilder.fromUriString(baseUrl + "/pblprfr/" + kopisId)
                .queryParam("service", serviceKey)
                .toUriString();
        ResponseEntity<byte[]> response = restTemplate.getForEntity(url, byte[].class);
        KopisDetailItem item = xmlMapper.readValue(
                new String(response.getBody(), StandardCharsets.UTF_8), KopisDetailResponse.class).getItem();
        return item == null ? List.of() : KopisTicketLinkPolicy.arrange(item.getRelates());
    }

    private record Target(Long id, String kopisId) {
    }

    private record SavedLinks(Long id, List<String> links) {
    }
}
