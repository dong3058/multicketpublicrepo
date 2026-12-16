package com.yeogong.demo.performance.repository;

import com.yeogong.demo.creator.dto.CreatorPerformanceDto;
import com.yeogong.demo.creator.CreatorPerformanceFilter;
import com.yeogong.demo.creator.dto.CreatorPerformanceResponse;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdvancePerformanceRepository#getCreatorsPerformances} — "진행중" 필터 검증.
 *
 * <p>기준: end_date(창작자 공연은 마지막 시즌 종료일)가 아직 지나지 않아야 진행중이다 — 오픈런도 같은 규칙.</p>
 */
// getCreatorsPerformances는 genreAssociations(LAZY)를 읽으므로, 운영(CreatorService의 @Transactional)처럼 트랜잭션
// 안에서 호출해야 한다 — open-in-view가 꺼져 있어 트랜잭션이 없으면 LazyInitializationException이 난다.
@Transactional
@SpringBootTest
@ActiveProfiles("test")
class AdvancePerformanceRepositoryCreatorFilterTest {

    @Autowired private AdvancePerformanceRepository advancePerformanceRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @MockBean private KopisScheduler kopisScheduler;

    private Member creator;
    private Long ongoingNormalId;
    private Long endedNormalId;
    private Long openRunId;
    private Long upcomingNormalId;
    private Long upcomingOpenRunId;

    @BeforeEach
    void setUp() {
        LocalDateTime now = LocalDateTime.now();
        creator = memberRepository.save(Member.builder()
                .email("creator-filter-" + UUID.randomUUID() + "@test.com")
                .nickName("크리에이터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());

        ongoingNormalId = performanceRepository.save(
                buildPerformance("진행중 일반공연", now.minusDays(10), now.plusDays(30), false)).getId();
        endedNormalId = performanceRepository.save(
                buildPerformance("종료된 일반공연", now.minusDays(60), now.minusDays(1), false)).getId();
        openRunId = performanceRepository.save(
                buildPerformance("오픈런 공연", now.minusDays(5), now.plusDays(40), true)).getId();
        upcomingNormalId = performanceRepository.save(
                buildPerformance("진행예정 일반공연", now.plusDays(5), now.plusDays(20), false)).getId();
        upcomingOpenRunId = performanceRepository.save(
                buildPerformance("진행예정 오픈런 공연", now.plusDays(7), now.plusDays(60), true)).getId();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.execute("DELETE FROM genre_association WHERE performance_id IN (SELECT id FROM performance WHERE kopis_id IS NULL)");
        jdbcTemplate.execute("DELETE FROM performance WHERE kopis_id IS NULL");
        jdbcTemplate.update("DELETE FROM member WHERE id = ?", creator.getId());
    }

    @Nested
    @DisplayName("ONGOING 필터")
    class OngoingFilter {

        @Test
        @DisplayName("진행 중인 일반 공연과 오픈런 공연이 포함된다")
        void includesOngoingNormalAndOpenRun() {
            CreatorPerformanceResponse result = advancePerformanceRepository
                    .getCreatorsPerformances(creator.getId(), 0L, CreatorPerformanceFilter.ONGOING, null, null, null);

            assertThat(ids(result)).contains(ongoingNormalId, openRunId);
        }

        @Test
        @DisplayName("종료된 일반 공연은 제외된다")
        void excludesEndedNormal() {
            CreatorPerformanceResponse result = advancePerformanceRepository
                    .getCreatorsPerformances(creator.getId(), 0L, CreatorPerformanceFilter.ONGOING, null, null, null);

            assertThat(ids(result)).doesNotContain(endedNormalId);
        }
    }

    @Nested
    @DisplayName("UPCOMING 필터")
    class UpcomingFilter {

        @Test
        @DisplayName("시작 전인 일반 공연과 시작 전인 오픈런 공연만 포함된다")
        void includesOnlyNotYetStarted() {
            CreatorPerformanceResponse result = advancePerformanceRepository
                    .getCreatorsPerformances(creator.getId(), 0L, CreatorPerformanceFilter.UPCOMING, null, null, null);

            assertThat(ids(result)).contains(upcomingNormalId, upcomingOpenRunId);
            assertThat(ids(result)).doesNotContain(ongoingNormalId, endedNormalId, openRunId);
        }

        @Test
        @DisplayName("다른 창작자의 시작 전 공연은 포함되지 않는다")
        void excludesOtherCreatorsPerformance() {
            Member other = memberRepository.save(Member.builder()
                    .email("creator-other-" + UUID.randomUUID() + "@test.com")
                    .nickName("다른크리에이터")
                    .loginType(LoginType.LOCAL)
                    .memberType(MemberType.CREATOR)
                    .memberStatus(MemberStatus.COMPLETE)
                    .emailWhiteList(EmailWhiteList.NONE)
                    .build());
            try {
                Long otherId = performanceRepository.save(Performance.builder()
                        .title("타인의 예정 공연")
                        .venue_name("테스트 극장")
                        .start_date(LocalDateTime.now().plusDays(3))
                        .end_date(LocalDateTime.now().plusDays(10))
                        .area("서울특별시")
                        .isOpenRun(false)
                        .runTime("120분")
                        .ageLimit(0)
                        .price(10000L)
                        .member(other)
                        .build()).getId();

                CreatorPerformanceResponse result = advancePerformanceRepository
                        .getCreatorsPerformances(creator.getId(), 0L, CreatorPerformanceFilter.UPCOMING, null, null, null);

                assertThat(ids(result)).doesNotContain(otherId);
            } finally {
                jdbcTemplate.execute("DELETE FROM performance WHERE member_id = " + other.getId());
                jdbcTemplate.update("DELETE FROM member WHERE id = ?", other.getId());
            }
        }
    }

    @Nested
    @DisplayName("ENDED 필터")
    class EndedFilter {

        @Test
        @DisplayName("종료된 일반 공연만 포함된다")
        void includesOnlyEndedNormal() {
            CreatorPerformanceResponse result = advancePerformanceRepository
                    .getCreatorsPerformances(creator.getId(), 0L, CreatorPerformanceFilter.ENDED, null, null, null);

            assertThat(ids(result)).contains(endedNormalId);
        }

        @Test
        @DisplayName("진행 중인 일반 공연과 오픈런 공연은 제외된다")
        void excludesOngoingNormalAndOpenRun() {
            CreatorPerformanceResponse result = advancePerformanceRepository
                    .getCreatorsPerformances(creator.getId(), 0L, CreatorPerformanceFilter.ENDED, null, null, null);

            assertThat(ids(result)).doesNotContain(ongoingNormalId, openRunId);
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private List<Long> ids(CreatorPerformanceResponse response) {
        return response.creatorPerformanceDtoList.stream()
                .map(CreatorPerformanceDto::getPerformanceId)
                .toList();
    }

    private Performance buildPerformance(String title, LocalDateTime startDate,
                                          LocalDateTime endDate, boolean isOpenRun) {
        return Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(startDate)
                .end_date(endDate)
                .area("서울특별시")
                .isOpenRun(isOpenRun)
                .runTime("120분")
                .ageLimit(0)
                .price(10000L)
                .member(creator)
                .build();
    }
}
