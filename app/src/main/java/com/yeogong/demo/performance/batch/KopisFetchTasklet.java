package com.yeogong.demo.performance.batch;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Genre;
import com.yeogong.demo.performance.dto.KopisListResponse;
import com.yeogong.demo.performance.dto.KopisPerformanceItem;
import com.yeogong.demo.performance.repository.PerformanceJdbcRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * KOPIS 공연 목록 한 카테고리(연극/뮤지컬/아동)를 한 번의 API 호출로 가져와 upsert하는 단일 Tasklet —
 * 카테고리별로 별도 Job Step에서 재사용된다({@code BatchConfig}). 이전에는 페이지(cpage)를 4분할 파티션 +
 * ItemReader/Processor/Writer로 병렬 수집했지만, 카테고리당 상한이 {@link #ROWS}건이라 파티셔닝 없이
 * 한 번의 호출로도 충분하다 — 병렬 처리 복잡도를 감수할 이유가 없다.
 *
 * <p>stdate~eddate(오늘~오늘+31일, {@code BatchConfig} 참고)는 KOPIS 공식 API 가이드상 한 번의
 * 호출에 허용되는 최대 범위(31일)에 맞춰져 있어 한 번의 호출로 끝난다.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class KopisFetchTasklet implements Tasklet {

    private static final int ROWS = 100;

    private final RestTemplate restTemplate;
    private final XmlMapper xmlMapper;
    private final String baseUrl;
    // KOPIS 목록 엔드포인트 경로 — 일반 공연은 "/pblprfr", 축제 공연은 "/prffest"(festival=Y만 반환).
    private final String endpoint;
    private final String serviceKey;
    private final String stdate;
    private final String eddate;
    private final String shcate;
    private final String kidstate;
    private final LocalDateTime syncedAt;
    private final PerformanceRepository performanceRepository;
    private final PerformanceJdbcRepository performanceJdbcRepository;
    private final GenreRepository genreRepository;
    private final KopisApiRateLimiter kopisApiRateLimiter;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        validateShcate();
        log.info("[KopisFetchBatch] 시작 — stdate={}, eddate={}, shcate={}, kidstate={}",
                stdate, eddate, shcate, kidstate);

        List<KopisPerformanceItem> items = fetch();
        if (items.isEmpty()) {
            return RepeatStatus.FINISHED;
        }

        upsert(items);
        log.info("[KopisFetchBatch] 완료 — shcate={}, kidstate={}, {}건 upsert", shcate, kidstate, items.size());
        return RepeatStatus.FINISHED;
    }

    /**
     * shcate는 Genre enum에 정의된 실제 KOPIS 코드값이어야 한다 — 오타/오기입 코드가 그대로
     * API 호출에 쓰이면 KOPIS가 빈 결과를 돌려줄 뿐 어디서도 에러가 나지 않아 발견이 늦어진다.
     */
    private void validateShcate() {
        if (shcate == null) return;
        try {
            Genre.fromShcate(shcate);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("[KopisFetchBatch] 잘못된 shcate 장르코드=" + shcate, e);
        }
    }

    /**
     * prfstate(공연상태코드)는 KOPIS 가이드상 필수 파라미터가 아니고 다중값 표기 방식도 문서에
     * 없어서, 의도적으로 생략한다 — 이제 stdate~eddate가 미래(오늘~오늘+31일) 방향이라 "공연예정"
     * 상태까지 함께 받아야 하는데, 과거처럼 "02"(공연중)만 고정하면 아직 개막 전인 예정작이
     * 걸러져버린다. 생략하면 상태 무관 전체가 내려오고, 이미 종료된 공연은 날짜창 자체가 미래
     * 방향이라 자연히 안 걸린다.
     */
    private List<KopisPerformanceItem> fetch() {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl + endpoint)
                .queryParam("service", serviceKey)
                .queryParam("stdate", stdate)
                .queryParam("eddate", eddate)
                .queryParam("cpage", 1)
                .queryParam("rows", ROWS);
        if (shcate != null) builder = builder.queryParam("shcate", shcate);
        if (kidstate != null) builder = builder.queryParam("kidstate", kidstate);
        String url = builder.toUriString();

        try {
            kopisApiRateLimiter.acquire();
            ResponseEntity<byte[]> responseEntity = restTemplate.getForEntity(url, byte[].class);
            String xml = new String(responseEntity.getBody(), StandardCharsets.UTF_8);
            KopisListResponse response = xmlMapper.readValue(xml, KopisListResponse.class);
            return response.getItems();
        } catch (Exception e) {
            log.error("[KopisFetchBatch] API 호출 실패 — shcate={}, kidstate={}, error={}", shcate, kidstate, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 기존 공연은 같은 트랜잭션 안에서 조회한 JPA 관리 엔티티를 그대로 변경한다 — dirty-checking으로
     * Step 커밋 시점에 자동 반영되므로 명시적 save가 필요 없다. 신규 공연만
     * {@link PerformanceJdbcRepository#bulkInsert}로 직접 insert한 뒤, 방금 생성된 행을 다시 조회해
     * (JDBC insert는 같은 커넥션/트랜잭션이라 즉시 보인다) 장르 연결만 JPA로 붙인다.
     */
    private void upsert(List<KopisPerformanceItem> items) {
        Map<GenreType, GenreEntity> genreMap = genreRepository.findAll().stream()
                .collect(Collectors.toMap(GenreEntity::getGenreType, g -> g));

        List<String> ids = items.stream().map(KopisPerformanceItem::getId).toList();
        Map<String, Performance> existingMap = performanceRepository.findAllByKopisIdIn(ids).stream()
                .collect(Collectors.toMap(Performance::getKopisId, p -> p));

        List<KopisPerformanceItem> newItems = new ArrayList<>();
        for (KopisPerformanceItem item : items) {
            Performance existing = existingMap.get(item.getId());
            if (existing == null) {
                newItems.add(item);
                continue;
            }
            existing.updatePerformanceIfExist(item, syncedAt);
            existing.replaceGenres(mergeMainGenres(existing, item.getGenre(), genreMap));
        }

        if (newItems.isEmpty()) {
            return;
        }

        performanceJdbcRepository.bulkInsert(newItems, syncedAt);

        List<String> newIds = newItems.stream().map(KopisPerformanceItem::getId).toList();
        Map<String, Performance> insertedMap = performanceRepository.findAllByKopisIdIn(newIds).stream()
                .collect(Collectors.toMap(Performance::getKopisId, p -> p));
        for (KopisPerformanceItem item : newItems) {
            Performance inserted = insertedMap.get(item.getId());
            if (inserted != null) {
                inserted.replaceGenres(mergeMainGenres(inserted, item.getGenre(), genreMap));
            }
        }
    }

    /**
     * 이 Step의 메인 장르(응답 장르명 + 아동 Step이면 CHILDREN_FAMILY, 축제 Step이면 FESTIVAL)를 항상 저장한다.
     * 다른 Step에서 이미 붙은 메인 장르는 유지하고(같은 공연이 여러 Step에 걸릴 수 있음), 상세 단계에서
     * 다시 판별되는 보조 장르(FREE/DAEHAKRO)만 비운다.
     */
    private List<GenreEntity> mergeMainGenres(Performance performance, String genreStr, Map<GenreType, GenreEntity> genreMap) {
        List<GenreEntity> merged = new ArrayList<>();
        for (GenreAssociation ga : performance.getGenreAssociations()) {
            GenreType type = ga.getGenre().getGenreType();
            if (type != GenreType.FREE && type != GenreType.DAEHAKRO) merged.add(ga.getGenre());
        }
        List<GenreEntity> stepGenres = new ArrayList<>(resolveGenres(genreStr, genreMap));
        if ("Y".equals(kidstate)) addStepGenre(stepGenres, GenreType.CHILDREN_FAMILY, genreMap);
        if ("/prffest".equals(endpoint)) addStepGenre(stepGenres, GenreType.FESTIVAL, genreMap);
        for (GenreEntity g : stepGenres) {
            if (merged.stream().noneMatch(m -> m.getGenreType() == g.getGenreType())) merged.add(g);
        }
        return merged;
    }

    private void addStepGenre(List<GenreEntity> genres, GenreType type, Map<GenreType, GenreEntity> genreMap) {
        GenreEntity entity = genreMap.get(type);
        if (entity != null) genres.add(entity);
    }

    private List<GenreEntity> resolveGenres(String genreStr, Map<GenreType, GenreEntity> genreMap) {
        if (genreStr == null || genreStr.isBlank()) return List.of();
        try {
            Genre kopisGenre = Genre.getGenreEnum(genreStr);
            GenreType genreType = GenreType.fromKopisGenre(kopisGenre);
            GenreEntity entity = genreMap.get(genreType);
            return entity != null ? List.of(entity) : List.of();
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }
}
