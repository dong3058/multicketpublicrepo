package com.yeogong.demo.settlement.batch;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 회차 단위 정산 배치의 실제 DB 동작 검증.
 *
 * <ul>
 *   <li>회차 선택 조건 — {@link SettlementBatchConfig}의 {@code ROUND_CONDITION}(Reader·Partitioner가 함께 쓰는 SQL)을
 *       그대로 꺼내 실제 Postgres에서 돌린다. 시즌 종료 여부와 무관하게 지난 미정산 회차를 고르는지 본다.</li>
 *   <li>{@link TicketDateRepository#markSettled} — 이미 정산된 회차는 덮어쓰지 않고, 넘긴 회차만 표시한다.</li>
 * </ul>
 */
// 주의: 이 클래스 안에 static @TestConfiguration을 두지 않는다. 바깥 클래스(필드 주입)와 @Nested 클래스(테스트
// 트랜잭션)의 컨텍스트 캐시 키가 갈라져, em이 트랜잭션에 안 묶인 다른 컨텍스트의 것이 되고 em.flush()가
// TransactionRequiredException으로 실패한다. JdbcTemplate은 @DataJpaTest 자동 설정이 제공한다.
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("정산 배치 — 회차 선택 조건과 회차 정산 완료 표시(실제 DB)")
class SettlementRoundSelectionTest {

    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TicketDateRepository ticketDateRepository;

    private final LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
    private Member creator;

    @BeforeEach
    void setUp() {
        creator = em.persist(Member.builder()
                .email("settle-round-" + UUID.randomUUID() + "@test.com")
                .nickName("창작자")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    @Nested
    @DisplayName("ROUND_CONDITION — 정산할 회차 선택")
    class RoundCondition {

        @Test
        @DisplayName("진행 중 시즌의 지난 미정산 회차도 고른다 — 시즌이 끝나기를 기다리지 않는다")
        void pastRoundOfOngoingSeason_isSelected() {
            Performance performance = persistPerformance(null);
            PerformanceSeason ongoing = persistSeason(performance, now.minusDays(10), now.plusDays(30));
            TicketDate pastRound = persistRound(performance, ongoing, now.minusDays(2), false);
            TicketDate futureRound = persistRound(performance, ongoing, now.plusDays(5), false);
            em.flush();

            assertThat(selectRounds(List.of(pastRound.getId(), futureRound.getId())))
                    .containsExactly(pastRound.getId());
        }

        @Test
        @DisplayName("끝난 시즌의 지난 미정산 회차도 고른다(시즌 상태로 거르지 않는다)")
        void pastRoundOfEndedSeason_isSelected() {
            Performance performance = persistPerformance(null);
            PerformanceSeason ended = persistSeason(performance, now.minusDays(20), now.minusDays(1));
            TicketDate round = persistRound(performance, ended, now.minusDays(1), false);
            em.flush();

            assertThat(selectRounds(List.of(round.getId()))).containsExactly(round.getId());
        }

        @Test
        @DisplayName("이미 정산된 회차(settled_at 있음)는 고르지 않는다")
        void settledRound_isExcluded() {
            Performance performance = persistPerformance(null);
            PerformanceSeason season = persistSeason(performance, now.minusDays(10), now.plusDays(30));
            TicketDate settled = persistRound(performance, season, now.minusDays(3), false);
            TicketDate unsettled = persistRound(performance, season, now.minusDays(3).plusHours(2), false);
            em.flush();
            jdbcTemplate.update("UPDATE ticket_date SET settled_at = ? WHERE id = ?",
                    Timestamp.valueOf(now.minusDays(1)), settled.getId());

            assertThat(selectRounds(List.of(settled.getId(), unsettled.getId())))
                    .containsExactly(unsettled.getId());
        }

        @Test
        @DisplayName("KOPIS 연동 공연의 회차는 고르지 않는다")
        void kopisRound_isExcluded() {
            Performance kopis = persistPerformance("KOPIS-" + UUID.randomUUID());
            PerformanceSeason season = persistSeason(kopis, now.minusDays(10), now.plusDays(30));
            TicketDate round = persistRound(kopis, season, now.minusDays(2), false);
            em.flush();

            assertThat(selectRounds(List.of(round.getId()))).isEmpty();
        }

        @Test
        @DisplayName("삭제된 회차라도 지났고 정산 전이면 고른다(이미 팔린 정산금은 지급해야 한다)")
        void deletedRound_isStillSelected() {
            Performance performance = persistPerformance(null);
            PerformanceSeason season = persistSeason(performance, now.minusDays(10), now.plusDays(30));
            TicketDate deleted = persistRound(performance, season, now.minusDays(2), true);
            em.flush();

            assertThat(selectRounds(List.of(deleted.getId()))).containsExactly(deleted.getId());
        }

        @Test
        @DisplayName("회차 일시가 기준 시각과 같으면 고른다(enable_date <= 기준 시각)")
        void roundAtReferenceTime_isSelected() {
            Performance performance = persistPerformance(null);
            PerformanceSeason season = persistSeason(performance, now.minusDays(10), now.plusDays(30));
            TicketDate atNow = persistRound(performance, season, now, false);
            em.flush();

            assertThat(selectRounds(List.of(atNow.getId()))).containsExactly(atNow.getId());
        }
    }

    @Nested
    @DisplayName("TicketDateRepository#markSettled — 회차 정산 완료 표시")
    class MarkSettled {

        @Test
        @DisplayName("넘긴 회차 중 정산 전인 것만 표시하고, 이미 표시된 회차의 시각은 덮어쓰지 않으며 바뀐 수를 돌려준다")
        void marksOnlyUnsettledRounds() {
            Performance performance = persistPerformance(null);
            TicketDate unsettled = persistRound(performance, null, now.minusDays(2), false);
            TicketDate alreadySettled = persistRound(performance, null, now.minusDays(3), false);
            TicketDate untouched = persistRound(performance, null, now.minusDays(4), false);
            em.flush();
            LocalDateTime earlier = now.minusDays(1);
            jdbcTemplate.update("UPDATE ticket_date SET settled_at = ? WHERE id = ?",
                    Timestamp.valueOf(earlier), alreadySettled.getId());

            int updated = ticketDateRepository.markSettled(
                    List.of(unsettled.getId(), alreadySettled.getId()), now);

            assertThat(updated).isEqualTo(1);
            assertThat(settledAtOf(unsettled.getId())).isEqualTo(now);
            assertThat(settledAtOf(alreadySettled.getId())).isEqualTo(earlier);
            assertThat(settledAtOf(untouched.getId())).isNull();
        }

        @Test
        @DisplayName("표시한 회차는 다음 배치의 선택 조건에서 빠진다")
        void markedRound_isNoLongerSelected() {
            Performance performance = persistPerformance(null);
            PerformanceSeason season = persistSeason(performance, now.minusDays(10), now.plusDays(30));
            TicketDate round = persistRound(performance, season, now.minusDays(2), false);
            em.flush();

            ticketDateRepository.markSettled(List.of(round.getId()), now);

            assertThat(selectRounds(List.of(round.getId()))).isEmpty();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────

    /** 배치 Reader·Partitioner와 같은 조건 SQL로, 주어진 회차 중 정산 대상을 고른다. */
    private List<Long> selectRounds(List<Long> ids) {
        String condition = (String) ReflectionTestUtils.getField(SettlementBatchConfig.class, "ROUND_CONDITION");
        String idList = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        return jdbcTemplate.queryForList(
                "SELECT ticket_date.id FROM ticket_date WHERE ticket_date.id IN (" + idList + ") AND "
                        + condition.formatted("?") + " ORDER BY ticket_date.id",
                Long.class, Timestamp.valueOf(now));
    }

    private LocalDateTime settledAtOf(Long ticketDateId) {
        Timestamp ts = jdbcTemplate.queryForObject(
                "SELECT settled_at FROM ticket_date WHERE id = ?", Timestamp.class, ticketDateId);
        return ts == null ? null : ts.toLocalDateTime();
    }

    private Performance persistPerformance(String kopisId) {
        Performance perf = Performance.builder()
                .kopisId(kopisId)
                .title("회차 정산 테스트 공연")
                .venue_name("테스트 공연장")
                .posterUrl("https://example.com/poster.jpg")
                .area("서울특별시")
                .member(creator)
                .isOpenRun(true)
                .build();
        return em.persist(perf);
    }

    private PerformanceSeason persistSeason(Performance performance, LocalDateTime start, LocalDateTime end) {
        return em.persist(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(start)
                .endDate(end)
                .ticketOpenDate(start.minusDays(5))
                .amount(100L)
                .build());
    }

    private TicketDate persistRound(Performance performance, PerformanceSeason season,
                                    LocalDateTime enableDate, boolean deleted) {
        TicketDate td = TicketDate.builder()
                .season(season)
                .enableDate(enableDate)
                .amountLeft(100L)
                .build();
        if (deleted) {
            ReflectionTestUtils.setField(td, "deleted", true);
        }
        return em.persist(td);
    }
}
