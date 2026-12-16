package com.yeogong.demo.payment.repository;

import com.yeogong.demo.admin.dto.AdminSessionOrderStatsDto;
import com.yeogong.demo.admin.dto.AdminSessionSeatStatsDto;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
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
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OrderAdvanceRepositoryImpl#getSessionStatistics(Long)}/{@link OrderAdvanceRepositoryImpl#getSessionSeatStatistics(Long)}
 * 실제 쿼리 검증. 관리자 공연 통계({@code GET /admin/performance/{performanceId}/statistics})가 쓰는
 * 두 쿼리다 — 건수·매출과 매수(좌석)를 왜 별도 쿼리로 나눴는지는 {@link AdminSessionSeatStatsDto} 참고.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, OrderAdvanceRepositoryImpl.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("OrderAdvanceRepositoryImpl — 관리자 공연 통계 쿼리 검증")
class OrderAdvanceRepositoryStatisticsTest {

    @Autowired private TestEntityManager em;
    @Autowired private OrderAdvanceRepositoryImpl orderAdvanceRepository;

    private Member creator;
    private Member buyer;

    @BeforeEach
    void setUp() {
        creator = persistMember("creator@test.com", MemberType.CREATOR);
        buyer = persistMember("buyer@test.com", MemberType.AUDIENCE);
        em.flush();
    }

    @Nested
    @DisplayName("getSessionStatistics — 회차별 건수·매출")
    class SessionStatistics {

        @Test
        @DisplayName("회차별로 SUCCESS/CANCEL 건수와 매출을 나눠 집계하고, PENDING/FAIL은 제외한다")
        void aggregatesPerSession_excludingPendingAndFail() {
            Performance performance = persistPerformance("공연A");
            TicketDate session1 = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
            TicketDate session2 = persistTicketDate(performance, LocalDateTime.now().plusDays(10), 50L);

            // 회차1: SUCCESS 2건 + CANCEL(원 결제 10,000원 중 7,000원 환불 → 3,000원 남음) 1건
            persistOrder(performance, session1, TicketOrderStatus.SUCCESS, 10_000L, 0L);
            persistOrder(performance, session1, TicketOrderStatus.SUCCESS, 10_000L, 0L);
            persistOrder(performance, session1, TicketOrderStatus.CANCEL, 10_000L, 7_000L);

            // 회차2: PENDING/FAIL만 존재 — 통계에서 전부 제외되어야 함
            persistOrder(performance, session2, TicketOrderStatus.PENDING, 10_000L, 0L);
            persistOrder(performance, session2, TicketOrderStatus.FAIL, 0L, 10_000L);
            em.flush();
            em.clear();

            List<AdminSessionOrderStatsDto> result = orderAdvanceRepository.getSessionStatistics(performance.getId());

            assertThat(result).hasSize(2);

            AdminSessionOrderStatsDto s1 = result.stream()
                    .filter(s -> s.getTicketDateId().equals(session1.getId())).findFirst().orElseThrow();
            assertThat(s1.getReservationCount()).isEqualTo(2L);
            assertThat(s1.getCancelCount()).isEqualTo(1L);
            assertThat(s1.getRevenue()).isEqualTo(10_000L + 10_000L + 3_000L);

            AdminSessionOrderStatsDto s2 = result.stream()
                    .filter(s -> s.getTicketDateId().equals(session2.getId())).findFirst().orElseThrow();
            assertThat(s2.getReservationCount()).isEqualTo(0L);
            assertThat(s2.getCancelCount()).isEqualTo(0L);
            assertThat(s2.getRevenue()).isEqualTo(0L);
        }

        @Test
        @DisplayName("주문이 하나도 없는 회차도 0건으로 목록에 포함된다 (LEFT JOIN)")
        void includesSessionsWithNoOrdersAsZero() {
            Performance performance = persistPerformance("공연B");
            TicketDate emptySession = persistTicketDate(performance, LocalDateTime.now().plusDays(3), 30L);
            em.flush();
            em.clear();

            List<AdminSessionOrderStatsDto> result = orderAdvanceRepository.getSessionStatistics(performance.getId());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTicketDateId()).isEqualTo(emptySession.getId());
            assertThat(result.get(0).getReservationCount()).isEqualTo(0L);
            assertThat(result.get(0).getCancelCount()).isEqualTo(0L);
            assertThat(result.get(0).getRevenue()).isEqualTo(0L);
        }

        @Test
        @DisplayName("회차 정원(capacity)은 회차가 속한 시즌의 좌석 수를 그대로 반환한다")
        void returnsPerformanceTicketAmountAsCapacity() {
            Performance performance = persistPerformance("공연C");
            persistTicketDate(performance, LocalDateTime.now().plusDays(3), 20L);
            seasonOf(performance).updateAmount(100L);
            em.flush();
            em.clear();

            List<AdminSessionOrderStatsDto> result = orderAdvanceRepository.getSessionStatistics(performance.getId());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getCapacity()).isEqualTo(100L);
        }
    }

    @Nested
    @DisplayName("getSessionSeatStatistics — 회차별 매수(좌석)")
    class SessionSeatStatistics {

        @Test
        @DisplayName("총 판매 좌석수는 SUCCESS 매수만, 현재 예매 인원은 PENDING+SUCCESS 매수를 합산한다")
        void aggregatesSeatsBySuccessAndPendingPlusSuccess() {
            Performance performance = persistPerformance("공연D");
            TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);

            persistOrderWithTicket(performance, session, TicketOrderStatus.SUCCESS, 2L);
            persistOrderWithTicket(performance, session, TicketOrderStatus.SUCCESS, 3L);
            persistOrderWithTicket(performance, session, TicketOrderStatus.PENDING, 4L);
            persistOrderWithTicket(performance, session, TicketOrderStatus.CANCEL, 10L);
            persistOrderWithTicket(performance, session, TicketOrderStatus.FAIL, 10L);
            em.flush();
            em.clear();

            List<AdminSessionSeatStatsDto> result = orderAdvanceRepository.getSessionSeatStatistics(performance.getId());

            assertThat(result).hasSize(1);
            AdminSessionSeatStatsDto stats = result.get(0);
            assertThat(stats.getTicketDateId()).isEqualTo(session.getId());
            assertThat(stats.getTotalSoldSeats()).isEqualTo(5L);           // SUCCESS(2+3)만
            assertThat(stats.getCurrentReservationSeats()).isEqualTo(9L);  // SUCCESS(2+3)+PENDING(4)
        }

        @Test
        @DisplayName("한 주문이 티켓 타입별로 여러 log 행을 가져도(fan-out) 매수를 중복 없이 정확히 합산한다")
        void sumsCorrectlyAcrossMultipleLogRowsPerOrder() {
            Performance performance = persistPerformance("공연E");
            TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);

            Order order = persistOrder(performance, session, TicketOrderStatus.SUCCESS, 10_000L, 0L);
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(2L).build());
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(8_000L).ticketType(TicketType.NORMAL).count(3L).build());
            em.flush();
            em.clear();

            List<AdminSessionSeatStatsDto> result = orderAdvanceRepository.getSessionSeatStatistics(performance.getId());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTotalSoldSeats()).isEqualTo(5L);
            assertThat(result.get(0).getCurrentReservationSeats()).isEqualTo(5L);
        }

        @Test
        @DisplayName("주문이 하나도 없는 회차도 0으로 목록에 포함된다 (LEFT JOIN)")
        void includesSessionsWithNoOrdersAsZero() {
            Performance performance = persistPerformance("공연F");
            TicketDate emptySession = persistTicketDate(performance, LocalDateTime.now().plusDays(3), 30L);
            em.flush();
            em.clear();

            List<AdminSessionSeatStatsDto> result = orderAdvanceRepository.getSessionSeatStatistics(performance.getId());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTicketDateId()).isEqualTo(emptySession.getId());
            assertThat(result.get(0).getTotalSoldSeats()).isEqualTo(0L);
            assertThat(result.get(0).getCurrentReservationSeats()).isEqualTo(0L);
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼
    // ══════════════════════════════════════════════════════════════════

    private Member persistMember(String email, MemberType type) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터-" + UUID.randomUUID())
                .loginType(LoginType.LOCAL)
                .memberType(type)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(String title) {
        Performance performance = Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title(title)
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().minusDays(1))
                .end_date(LocalDateTime.now().plusDays(30))
                .area("서울특별시")
                .isOpenRun(false)
                .member(creator)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build();
        return em.persist(performance);
    }

    // 회차 정원은 회차가 속한 시즌의 좌석 수를 본다 — 공연마다 시즌 하나를 만들어 회차를 묶는다.
    private final java.util.Map<Long, PerformanceSeason> seasons = new java.util.HashMap<>();

    private PerformanceSeason seasonOf(Performance performance) {
        return seasons.computeIfAbsent(performance.getId(), id -> em.persist(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(performance.getStart_date())
                .endDate(performance.getEnd_date())
                .ticketOpenDate(performance.getTicketOpenDate())
                .amount(performance.getTicketAmount())
                .build()));
    }

    private TicketDate persistTicketDate(Performance performance, LocalDateTime enableDate, Long amountLeft) {
        return em.persist(TicketDate.builder()
                .performance(performance)
                .season(seasonOf(performance))
                .enableDate(enableDate)
                .amountLeft(amountLeft)
                .build());
    }

    /**
     * @param paidAmount   최초 결제(확정) 금액. CANCEL이면 이 값에서 refundAmount를 뺀 나머지가
     *                     최종 {@code order.paidAmount}로 남는다({@link Order#cancelOrder(LocalDateTime, long)}).
     * @param refundAmount CANCEL일 때만 의미 있는 실제 환불액. SUCCESS/PENDING/FAIL이면 무시된다.
     */
    private Order persistOrder(Performance performance, TicketDate ticketDate, TicketOrderStatus status,
                                long paidAmount, long refundAmount) {
        Order order = Order.builder()
                .member(buyer)
                .paymentKey("pk-" + UUID.randomUUID())
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build();
        order.recordPaidAmount(paidAmount);
        if (status == TicketOrderStatus.CANCEL) {
            order.cancelOrder(LocalDateTime.now(), refundAmount);
        }
        return em.persist(order);
    }

    /** 매수(count) 검증 전용 — 주문 하나에 {@code TicketPurChaseLog} 한 행(count매)을 붙여서 저장한다. */
    private Order persistOrderWithTicket(Performance performance, TicketDate ticketDate, TicketOrderStatus status, long count) {
        Order order = persistOrder(performance, ticketDate, status, 10_000L * count, status == TicketOrderStatus.CANCEL ? 10_000L * count : 0L);
        em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(count).build());
        return order;
    }
}
