package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AdvancePerformanceRepository.getImminentPerformances()의 실제 쿼리 검증 — task.md 7·8번.
 * start_date가 정렬·커서 기준이라 QPerformance.id 단일 비교로는 키셋 페이지네이션이 성립하지
 * 않는다는 게 이 메서드의 핵심이라, Mockito가 아니라 실제 Postgres로 검증한다.
 */
@SpringBootTest
@ActiveProfiles("test")
class AdvancePerformanceRepositoryImminentTest {

    @Autowired private AdvancePerformanceRepository advancePerformanceRepository;
    @Autowired private PerformanceRepository         performanceRepository;
    @Autowired private JdbcTemplate                  jdbcTemplate;

    @MockBean private KopisScheduler kopisScheduler;

    @AfterEach
    void cleanup() {
        jdbcTemplate.execute("DELETE FROM genre_association WHERE performance_id IN (SELECT id FROM performance WHERE kopis_id IS NULL)");
        jdbcTemplate.execute("DELETE FROM performance WHERE kopis_id IS NULL");
    }

    @Test
    @DisplayName("초회 요청(cursorId=0, cursorStartDate=null)이면 D-7 이내인 공연만 시작일 오름차순으로 반환한다")
    void firstPage_returnsOnlyWithinWindow_orderedByStartDateAscending() {
        Performance tooLate = performanceRepository.save(buildPerformance("8일 후", LocalDateTime.now().plusDays(8)));
        Performance past = performanceRepository.save(buildPerformance("이미 시작함", LocalDateTime.now().minusDays(1)));
        Performance far = performanceRepository.save(buildPerformance("5일 후", LocalDateTime.now().plusDays(5)));
        Performance near = performanceRepository.save(buildPerformance("1일 후", LocalDateTime.now().plusDays(1)));

        ImminentPerformanceResponse result = advancePerformanceRepository.getImminentPerformances(0L, null, null);

        assertThat(result.getPerformanceListDtoList())
                .extracting(PerformanceListDto::getId)
                .containsExactly(near.getId(), far.getId());
        assertThat(result.getPerformanceListDtoList())
                .extracting(PerformanceListDto::getId)
                .doesNotContain(tooLate.getId(), past.getId());
        assertThat(result.getHasNext()).isFalse();
    }

    @Test
    @DisplayName("응답의 cursorId/cursorStartDate는 마지막 항목 값이고, 그대로 다음 요청에 넘기면 이어서 조회된다")
    void response_carriesLastItemCursor_andContinuesNextPage() {
        Performance p1 = performanceRepository.save(buildPerformance("1일 후", LocalDateTime.now().plusDays(1)));
        Performance p2 = performanceRepository.save(buildPerformance("2일 후", LocalDateTime.now().plusDays(2)));
        Performance p3 = performanceRepository.save(buildPerformance("3일 후", LocalDateTime.now().plusDays(3)));

        ImminentPerformanceResponse page1 = advancePerformanceRepository.getImminentPerformances(0L, null, null);
        assertThat(page1.getCursorId()).isEqualTo(p3.getId());
        // DB 왕복 시 컬럼 정밀도(마이크로초)로 잘려 나노초 단위가 달라질 수 있다.
        assertThat(page1.getCursorStartDate()).isEqualToIgnoringNanos(p3.getStart_date());

        // 커서를 p1 지점으로 직접 지정 — DB 재조회 없이 요청값만으로 다음 페이지가 정해진다.
        ImminentPerformanceResponse page2 = advancePerformanceRepository.getImminentPerformances(
                p1.getId(), p1.getStart_date(), null);

        assertThat(page2.getPerformanceListDtoList())
                .extracting(PerformanceListDto::getId)
                .containsExactly(p2.getId(), p3.getId());
    }

    @Test
    @DisplayName("start_date가 동일하면 id 오름차순으로 동점 처리(tie-break)된다")
    void sameStartDate_tieBreaksById() {
        LocalDateTime sameStart = LocalDateTime.now().plusDays(2);
        Performance first = performanceRepository.save(buildPerformance("동시각-먼저저장", sameStart));
        Performance second = performanceRepository.save(buildPerformance("동시각-나중저장", sameStart));

        ImminentPerformanceResponse page1 = advancePerformanceRepository.getImminentPerformances(0L, null, null);
        assertThat(page1.getPerformanceListDtoList())
                .extracting(PerformanceListDto::getId)
                .containsExactly(first.getId(), second.getId());

        ImminentPerformanceResponse page2 = advancePerformanceRepository.getImminentPerformances(
                first.getId(), first.getStart_date(), null);
        assertThat(page2.getPerformanceListDtoList())
                .extracting(PerformanceListDto::getId)
                .containsExactly(second.getId());
    }

    @Test
    @DisplayName("11건 이상이면 10건만 반환하고 hasNext=true, 11번째는 다음 페이지 조회 대상이다")
    void moreThanPageSize_hasNextTrue() {
        for (int i = 0; i < 11; i++) {
            performanceRepository.save(buildPerformance("공연" + i, LocalDateTime.now().plusHours(i + 1)));
        }

        ImminentPerformanceResponse result = advancePerformanceRepository.getImminentPerformances(0L, null, null);

        assertThat(result.getPerformanceListDtoList()).hasSize(10);
        assertThat(result.getHasNext()).isTrue();
    }

    @Test
    @DisplayName("결과가 비어있으면 cursorId/cursorStartDate 둘 다 null이다")
    void emptyResult_cursorFieldsAreNull() {
        ImminentPerformanceResponse result = advancePerformanceRepository.getImminentPerformances(0L, null, null);

        assertThat(result.getPerformanceListDtoList()).isEmpty();
        assertThat(result.getCursorId()).isNull();
        assertThat(result.getCursorStartDate()).isNull();
    }

    private Performance buildPerformance(String title, LocalDateTime startDate) {
        return Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(startDate)
                .end_date(startDate.plusHours(2))
                .area("서울특별시")
                .isOpenRun(false)
                .runTime("120분")
                .ageLimit(0)
                .price(10000L)
                .build();
    }
}
