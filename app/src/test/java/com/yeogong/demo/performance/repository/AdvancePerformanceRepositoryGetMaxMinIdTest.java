package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AdvancePerformanceRepository.getMaxMinId()의 실제 쿼리 검증 — Postgres에 직접 붙여
 * QueryDSL이 max()/min()을 진짜로 한 행(Tuple)에 담아 반환하는지, 그리고 그 행에서
 * index 0(max)/index 1(min)을 각각 정확히 읽어오는지 확인한다(예전엔 이 인덱싱이 잘못돼
 * min값이 절대 담기지 않았다 — task.md 1번 참고).
 */
@SpringBootTest
@ActiveProfiles("test")
class AdvancePerformanceRepositoryGetMaxMinIdTest {

    @Autowired private AdvancePerformanceRepository advancePerformanceRepository;
    @Autowired private PerformanceRepository        performanceRepository;
    @Autowired private JdbcTemplate                 jdbcTemplate;

    @MockBean private KopisScheduler kopisScheduler;

    @AfterEach
    void cleanup() {
        jdbcTemplate.execute("DELETE FROM genre_association WHERE performance_id IN (SELECT id FROM performance WHERE kopis_id IS NULL)");
        jdbcTemplate.execute("DELETE FROM performance WHERE kopis_id IS NULL");
    }

    @Test
    @DisplayName("syncedAt 기준을 만족하는 공연 중 max id는 첫 번째, min id는 두 번째 원소로 반환된다")
    void returnsMaxAndMinId_ofMatchingPerformances() {
        LocalDateTime threshold = LocalDateTime.now();

        // threshold보다 이전에 동기화되어 필터에서 제외되어야 하는 공연
        performanceRepository.save(buildPerformance("기준 이전 동기화", threshold.minusDays(2)));
        // threshold 이후 동기화되어 포함되어야 하는 공연 2개 — id는 저장 순서대로 증가한다
        Performance older = performanceRepository.save(buildPerformance("기준 이후 동기화-먼저", threshold.plusSeconds(1)));
        Performance newer = performanceRepository.save(buildPerformance("기준 이후 동기화-나중", threshold.plusSeconds(2)));

        List<Long> result = advancePerformanceRepository.getMaxMinId(threshold);

        assertThat(result).hasSize(2);
        assertThat(result.get(0)).isEqualTo(newer.getId());  // max = 나중에 저장된(더 큰) id
        assertThat(result.get(1)).isEqualTo(older.getId());  // min = 먼저 저장된(더 작은) id
    }

    @Test
    @DisplayName("조건을 만족하는 공연이 하나도 없으면 max/min 둘 다 null로 반환된다")
    void returnsNulls_whenNoPerformanceMatches() {
        LocalDateTime threshold = LocalDateTime.now();
        performanceRepository.save(buildPerformance("기준 이전 동기화", threshold.minusDays(2)));

        List<Long> result = advancePerformanceRepository.getMaxMinId(threshold);

        assertThat(result).hasSize(2);
        assertThat(result.get(0)).isNull();
        assertThat(result.get(1)).isNull();
    }

    private Performance buildPerformance(String title, LocalDateTime syncedAt) {
        return Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().minusDays(1))
                .end_date(LocalDateTime.now().plusDays(30))
                .area("서울특별시")
                .isOpenRun(false)
                .syncedAt(syncedAt)
                .runTime("120분")
                .ageLimit(0)
                .price(10000L)
                .build();
    }
}
