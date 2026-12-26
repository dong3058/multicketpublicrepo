package com.yeogong.demo.payment.adapter;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.port.OrderStockPort.ReleaseOutcome;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OrderStockJdbcAdapter#releaseOrder}의 재고 복원 상한이 공연의 활성 시즌이 아니라 회차가 속한 시즌의 좌석 수인지
 * 실제 Postgres로 검증한다. 좌석 수가 다른 시즌 2개를 두고, 활성이 아닌 시즌의 회차를 결제 실패·취소로 되돌린다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, OrderStockJdbcAdapter.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("OrderStockJdbcAdapter.releaseOrder — 회차 시즌 기준 재고 복원 상한")
class OrderStockReleaseSeasonCapTest {

    private static final long RELEASED_COUNT = 2L;

    @Autowired private TestEntityManager em;
    @Autowired private OrderStockJdbcAdapter adapter;
    @Autowired private JdbcTemplate jdbc;

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"PENDING, FAIL", "SUCCESS, CANCEL"})
    @DisplayName("회차 시즌(30석)이 활성 시즌(10석)보다 크면 활성 시즌 좌석 수를 넘어도 복원한다")
    void largerInactiveSeason_restoresBeyondActiveSeasonAmount(TicketOrderStatus from, TicketOrderStatus to) {
        Fixture fixture = givenOrderInInactiveSeason(10L, 30L, 20L, from);

        ReleaseOutcome outcome = release(fixture, from, to);

        assertThat(outcome).isEqualTo(new ReleaseOutcome(true, RELEASED_COUNT, true));
        assertThat(amountLeft(fixture)).isEqualTo(22L);
        assertReleased(fixture, to);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"PENDING, FAIL", "SUCCESS, CANCEL"})
    @DisplayName("회차 시즌(10석)이 활성 시즌(30석)보다 작으면 회차 시즌 좌석 수를 넘는 복원은 하지 않고 주문만 확정한다")
    void smallerInactiveSeason_doesNotRestoreBeyondOwnAmount(TicketOrderStatus from, TicketOrderStatus to) {
        Fixture fixture = givenOrderInInactiveSeason(30L, 10L, 9L, from);

        ReleaseOutcome outcome = release(fixture, from, to);

        assertThat(outcome).isEqualTo(new ReleaseOutcome(true, RELEASED_COUNT, false));
        assertThat(amountLeft(fixture)).isEqualTo(9L);
        assertReleased(fixture, to);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"PENDING, FAIL", "SUCCESS, CANCEL"})
    @DisplayName("복원 결과가 회차 시즌 좌석 수와 정확히 같으면 복원한다(경계값)")
    void smallerInactiveSeason_restoresUpToOwnAmount(TicketOrderStatus from, TicketOrderStatus to) {
        Fixture fixture = givenOrderInInactiveSeason(30L, 10L, 8L, from);

        ReleaseOutcome outcome = release(fixture, from, to);

        assertThat(outcome).isEqualTo(new ReleaseOutcome(true, RELEASED_COUNT, true));
        assertThat(amountLeft(fixture)).isEqualTo(10L);
        assertReleased(fixture, to);
    }

    // ── 픽스처·헬퍼 ──────────────────────────────────────────────────────

    private record Fixture(Order order, Long ticketDateId) {
    }

    private Fixture givenOrderInInactiveSeason(long activeAmount, long inactiveAmount, long amountLeft,
                                               TicketOrderStatus status) {
        Member member = em.persist(Member.builder()
                .email("season-cap-" + UUID.randomUUID() + "@example.com")
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        Performance performance = em.persist(Performance.builder()
                .title("시즌별 재고 상한 테스트 공연")
                .venue_name("테스트 극장")
                .area("서울특별시")
                .isOpenRun(true)
                .build());
        PerformanceSeason active = persistSeason(performance, 1, 10, activeAmount);
        PerformanceSeason inactive = persistSeason(performance, 2, 40, inactiveAmount);
        performance.updateCurrentSeasonId(active.getId());

        TicketDate ticketDate = em.persist(TicketDate.builder()
                .season(inactive)
                .enableDate(inactive.getStartDate())
                .amountLeft(amountLeft)
                .build());
        Order order = em.persist(Order.builder()
                .member(member)
                .performance(performance)
                .paymentKey("pk-" + UUID.randomUUID())
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build());
        em.persist(TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(RELEASED_COUNT).build());
        em.flush();
        em.clear();
        return new Fixture(order, ticketDate.getId());
    }

    private PerformanceSeason persistSeason(Performance performance, int seasonNo, int startAfterDays, long amount) {
        LocalDateTime start = LocalDateTime.now().plusDays(startAfterDays);
        return em.persist(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(seasonNo)
                .startDate(start)
                .endDate(start.plusDays(20))
                .amount(amount)
                .build());
    }

    /** 상태를 바꾼 주문은 영속성 컨텍스트에서 분리돼 있어, DB 변경은 releaseOrder의 SQL로만 일어난다. */
    private ReleaseOutcome release(Fixture fixture, TicketOrderStatus from, TicketOrderStatus to) {
        ReflectionTestUtils.setField(fixture.order(), "ticketOrderStatus", to);
        return adapter.releaseOrder(fixture.order(), from, List.of());
    }

    private void assertReleased(Fixture fixture, TicketOrderStatus expected) {
        Long orderId = fixture.order().getOrderId();
        assertThat(jdbc.queryForObject("SELECT ticket_order_status FROM orders WHERE order_id = ?",
                String.class, orderId)).isEqualTo(expected.name());
        assertThat(jdbc.queryForObject("SELECT count FROM ticket_pur_chase_log WHERE order_order_id = ?",
                Long.class, orderId)).isZero();
    }

    private long amountLeft(Fixture fixture) {
        return jdbc.queryForObject("SELECT amount_left FROM ticket_date WHERE id = ?",
                Long.class, fixture.ticketDateId());
    }
}
