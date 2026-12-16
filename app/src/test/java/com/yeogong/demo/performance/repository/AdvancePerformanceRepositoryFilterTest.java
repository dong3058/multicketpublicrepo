package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AdvancePerformanceRepository.buildFilter() 의 isOpenRun 통합 조건 검증.
 *
 * <p>isOpenRun 3-way 분기 (오픈런도 end_date가 null이 아니면 종료 여부를 따진다 — KOPIS 등
 * 외부 동기화 데이터가 과거 end_date를 잘못 채워 넣는 경우가 있어서다):
 * <ul>
 *   <li>true  → isOpenRun=true AND (end_date IS NULL OR end_date &gt; now)</li>
 *   <li>false → isOpenRun=false AND end_date &gt; now (오픈런 제외)</li>
 *   <li>null  → (end_date IS NULL OR end_date &gt; now) (둘 다 포함, 단 종료된 것은 제외)</li>
 * </ul>
 * </p>
 */
@SpringBootTest
@ActiveProfiles("test")
class AdvancePerformanceRepositoryFilterTest {

    @Autowired private AdvancePerformanceRepository advancePerformanceRepository;
    @Autowired private PerformanceRepository        performanceRepository;
    @Autowired private JdbcTemplate                 jdbcTemplate;

    @MockBean private KopisScheduler  kopisScheduler;

    private Long activeNormalId;
    private Long endedNormalId;
    private Long openRunId;
    private Long endedOpenRunId;

    @BeforeEach
    void setUp() {
        LocalDateTime now = LocalDateTime.now();

        Performance activeNormal = performanceRepository.save(buildPerformance(
                "진행중 일반공연", now.minusDays(10), now.plusDays(30), false));
        Performance endedNormal = performanceRepository.save(buildPerformance(
                "종료된 일반공연", now.minusDays(60), now.minusDays(1), false));
        Performance openRun = performanceRepository.save(buildPerformance(
                "오픈런 공연", now.minusDays(5), null, true));
        // KOPIS 등 외부 동기화 데이터가 오픈런인데도 end_date를 과거로 잘못 채워 넣은 케이스.
        Performance endedOpenRun = performanceRepository.save(buildPerformance(
                "종료된 오픈런 공연", now.minusDays(100), now.minusDays(1), true));

        activeNormalId = activeNormal.getId();
        endedNormalId  = endedNormal.getId();
        openRunId      = openRun.getId();
        endedOpenRunId = endedOpenRun.getId();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.execute("DELETE FROM genre_association WHERE performance_id IN (SELECT id FROM performance WHERE kopis_id IS NULL)");
        jdbcTemplate.execute("DELETE FROM performance WHERE kopis_id IS NULL");
    }

    // ── isOpenRun 필터 없음 (전체 목록) ──────────────────────────────────

    @Nested
    @DisplayName("isOpenRun 필터 없음 (전체 조회)")
    class NoIsOpenRunFilter {

        @Test
        @DisplayName("진행 중인 일반 공연은 결과에 포함된다")
        void activeNormal_included() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(null), null);
            assertThat(ids(result)).contains(activeNormalId);
        }

        @Test
        @DisplayName("종료된 일반 공연은 결과에서 제외된다")
        void endedNormal_excluded() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(null), null);
            assertThat(ids(result)).doesNotContain(endedNormalId);
        }

        @Test
        @DisplayName("오픈런 공연(end_date=null)은 결과에 포함된다")
        void openRun_included() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(null), null);
            assertThat(ids(result)).contains(openRunId);
        }

        @Test
        @DisplayName("오픈런이어도 end_date가 과거면 결과에서 제외된다")
        void endedOpenRun_excluded() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(null), null);
            assertThat(ids(result)).doesNotContain(endedOpenRunId);
        }
    }

    // ── isOpenRun=true 필터 ───────────────────────────────────────────────

    @Nested
    @DisplayName("isOpenRun=true 필터")
    class IsOpenRunTrueFilter {

        @Test
        @DisplayName("오픈런 공연만 반환된다")
        void onlyOpenRun_returned() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(true), null);
            assertThat(ids(result)).contains(openRunId);
        }

        @Test
        @DisplayName("일반 공연(진행 중 포함)은 제외된다")
        void normalPerformance_excluded() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(true), null);
            assertThat(ids(result)).doesNotContain(activeNormalId, endedNormalId);
        }

        @Test
        @DisplayName("오픈런이어도 end_date가 과거면 제외된다")
        void endedOpenRun_excluded() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(true), null);
            assertThat(ids(result)).doesNotContain(endedOpenRunId);
        }
    }

    // ── isOpenRun=false 필터 ──────────────────────────────────────────────

    @Nested
    @DisplayName("isOpenRun=false 필터")
    class IsOpenRunFalseFilter {

        @Test
        @DisplayName("진행 중인 일반 공연은 포함된다")
        void activeNormal_included() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(false), null);
            assertThat(ids(result)).contains(activeNormalId);
        }

        @Test
        @DisplayName("종료된 일반 공연은 제외된다")
        void endedNormal_excluded() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(false), null);
            assertThat(ids(result)).doesNotContain(endedNormalId);
        }

        @Test
        @DisplayName("오픈런 공연은 제외된다")
        void openRun_excluded() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(false), null);
            assertThat(ids(result)).doesNotContain(openRunId);
        }
    }

    // ── region 필터 ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("region 필터")
    class RegionFilter {

        @Test
        @DisplayName("region 지정 시 해당 region에 속한 공연만 반환된다")
        void region_filtersToMatchingPerformancesOnly() {
            LocalDateTime now = LocalDateTime.now();
            Performance seoul = performanceRepository.save(buildPerformanceWithArea(
                    "서울 공연", now.minusDays(1), now.plusDays(30), false, "서울특별시"));
            Performance busan = performanceRepository.save(buildPerformanceWithArea(
                    "부산 공연", now.minusDays(1), now.plusDays(30), false, "부산광역시"));

            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(regionReq(Region.BUSAN), null);

            assertThat(ids(result)).contains(busan.getId());
            assertThat(ids(result)).doesNotContain(seoul.getId());
        }

        @Test
        @DisplayName("region 미지정 시 모든 region의 공연이 반환된다")
        void noRegion_includesAllRegions() {
            LocalDateTime now = LocalDateTime.now();
            Performance seoul = performanceRepository.save(buildPerformanceWithArea(
                    "서울 공연2", now.minusDays(1), now.plusDays(30), false, "서울특별시"));
            Performance busan = performanceRepository.save(buildPerformanceWithArea(
                    "부산 공연2", now.minusDays(1), now.plusDays(30), false, "부산광역시"));

            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(null), null);

            assertThat(ids(result)).contains(seoul.getId(), busan.getId());
        }
    }

    // ── task.md 1번: 응답에 적용된 필터 값 echo ──────────────────────────

    @Nested
    @DisplayName("적용된 필터 값 응답 echo")
    class AppliedFilterEcho {

        @Test
        @DisplayName("요청에 담긴 필터 값을 응답의 appliedXxx 필드로 그대로 되돌려준다")
        void repliesAppliedFilterValues() {
            PerformancePageRequest req = new PerformancePageRequest();
            ReflectionTestUtils.setField(req, "cursorId", 0L);
            ReflectionTestUtils.setField(req, "keyword", "레미제라블");
            ReflectionTestUtils.setField(req, "region", Region.BUSAN);
            ReflectionTestUtils.setField(req, "isOpenRun", false);
            ReflectionTestUtils.setField(req, "price", 50000L);

            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(req, null);

            assertThat(result.getAppliedKeyword()).isEqualTo("레미제라블");
            assertThat(result.getAppliedRegion()).isEqualTo(Region.BUSAN);
            assertThat(result.getAppliedIsOpenRun()).isFalse();
            assertThat(result.getAppliedPrice()).isEqualTo(50000L);
        }

        @Test
        @DisplayName("필터를 지정하지 않으면 appliedXxx 필드는 null이다")
        void nullWhenFilterNotSpecified() {
            ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(null), null);

            assertThat(result.getAppliedKeyword()).isNull();
            assertThat(result.getAppliedGenre()).isNull();
            assertThat(result.getAppliedRegion()).isNull();
            assertThat(result.getAppliedPrice()).isNull();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private PerformancePageRequest pageReq(Boolean isOpenRun) {
        PerformancePageRequest req = new PerformancePageRequest();
        ReflectionTestUtils.setField(req, "cursorId", 0L);
        ReflectionTestUtils.setField(req, "isOpenRun", isOpenRun);
        return req;
    }

    private PerformancePageRequest regionReq(Region region) {
        PerformancePageRequest req = new PerformancePageRequest();
        ReflectionTestUtils.setField(req, "cursorId", 0L);
        ReflectionTestUtils.setField(req, "region", region);
        return req;
    }

    private java.util.List<Long> ids(ResponsePerformanceDto dto) {
        return dto.getPerformanceListDtoList().stream()
                .map(PerformanceListDto::getId)
                .toList();
    }

    private Performance buildPerformance(String title, LocalDateTime startDate,
                                          LocalDateTime endDate, boolean isOpenRun) {
        return buildPerformanceWithArea(title, startDate, endDate, isOpenRun, "서울특별시");
    }

    private Performance buildPerformanceWithArea(String title, LocalDateTime startDate,
                                                  LocalDateTime endDate, boolean isOpenRun, String area) {
        Performance p = Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(startDate)
                .end_date(endDate)
                .area(area)
                .isOpenRun(isOpenRun)
                .runTime("120분")
                .ageLimit(0)
                .price(10000L)
                .build();
        return p;
    }
}
