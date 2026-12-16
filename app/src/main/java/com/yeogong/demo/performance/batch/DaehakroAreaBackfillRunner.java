package com.yeogong.demo.performance.batch;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.KopisDetailItem;
import com.yeogong.demo.performance.dto.KopisDetailResponse;
import com.yeogong.demo.performance.dto.Region;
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
import java.util.List;

/**
 * 지역이 대학로(DAEHAKRO)로 남아 있는 공연의 area/region을 실제 시/도로 다시 채우는 일회성 백필.
 *
 * <p>대학로는 지역이 아니라 장르(GenreType.DAEHAKRO)로 합쳐져 Area/Region enum에서 DAEHAKRO가 빠졌다.
 * 094 changelog는 대학로 장르 연결만 붙이고 공연 지역은 일괄로 바꾸지 않는다 — 대학로를 서울로 뭉개지
 * 않고 KOPIS 원본 지역을 다시 받아 채우기 위해서다.</p>
 *
 * <ul>
 *   <li>KOPIS 공연: 상세 API(/pblprfr/{kopisId})의 지역명으로 채운다.</li>
 *   <li>창작자 공연(kopis_id 없음): 다시 받을 원본이 없어 대학로가 있는 서울로 채운다.</li>
 *   <li>KOPIS 상세 조회 실패: ETC로 둔다. 다음 KOPIS 수집에서 이 공연이 다시 수집되면 목록 지역이나
 *       상세 단계의 Performance.fillAreaIfUnknown()이 다시 채운다.</li>
 * </ul>
 *
 * <p>DAEHAKRO 값이 남은 행은 Area/Region enum으로 읽을 수 없으므로 엔티티가 아니라 JDBC로 원본 문자열을
 * 직접 읽고 쓴다. 대상이 없으면 조회 한 번으로 끝나므로, 백필이 끝난 뒤에는 기동마다 비용이 거의 없다.</p>
 */
@Slf4j
// 대상 백필이 끝나 비활성화 — 다시 돌려야 하면 @Component를 주석 해제.
// @Component
@Order(3)
@RequiredArgsConstructor
public class DaehakroAreaBackfillRunner implements ApplicationRunner {

    private static final String LEGACY_DAEHAKRO = "DAEHAKRO";

    private final JdbcTemplate jdbcTemplate;
    private final RestTemplate restTemplate;
    private final KopisApiRateLimiter kopisApiRateLimiter;
    private final XmlMapper xmlMapper = XmlMapper.builder().build();

    @Value("${kopis.key}")
    private String serviceKey;

    @Value("${kopis.base-url}")
    private String baseUrl;

    @Override
    public void run(ApplicationArguments args) {
        List<Target> targets = jdbcTemplate.query(
                "SELECT id, kopis_id FROM performance WHERE area = ? OR region = ?",
                (rs, i) -> new Target(rs.getLong("id"), rs.getString("kopis_id")),
                LEGACY_DAEHAKRO, LEGACY_DAEHAKRO);
        if (targets.isEmpty()) return;

        log.info("대학로 지역 백필 시작: {}건", targets.size());
        for (Target target : targets) {
            Area area = resolveArea(target);
            jdbcTemplate.update("UPDATE performance SET area = ?, region = ? WHERE id = ?",
                    area.name(), Region.from(area).name(), target.id());
        }
        log.info("대학로 지역 백필 완료: {}건", targets.size());
    }

    private Area resolveArea(Target target) {
        if (target.kopisId() == null || target.kopisId().isBlank()) return Area.SEOUL;
        try {
            kopisApiRateLimiter.acquire();
            String url = UriComponentsBuilder.fromUriString(baseUrl + "/pblprfr/" + target.kopisId())
                    .queryParam("service", serviceKey)
                    .toUriString();
            ResponseEntity<byte[]> response = restTemplate.getForEntity(url, byte[].class);
            KopisDetailItem item = xmlMapper.readValue(
                    new String(response.getBody(), StandardCharsets.UTF_8), KopisDetailResponse.class).getItem();
            if (item == null || item.getArea() == null || item.getArea().isBlank()) return Area.ETC;
            return Area.resolveFromKoreanName(item.getArea());
        } catch (Exception e) {
            log.warn("대학로 지역 백필 중 KOPIS 상세 조회 실패 — ETC로 둔다. performanceId={}, kopisId={}",
                    target.id(), target.kopisId(), e);
            return Area.ETC;
        }
    }

    private record Target(Long id, String kopisId) {
    }
}
