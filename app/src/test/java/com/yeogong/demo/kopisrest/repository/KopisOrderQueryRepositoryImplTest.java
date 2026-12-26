package com.yeogong.demo.kopisrest.repository;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.kopisrest.dto.IdRange;
import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
 * {@link KopisOrderQueryRepositoryImpl} 실제 쿼리 검증 — paid_at/cancel_at 구간 판정과 집계가
 * QueryDSL 작성 실수 없이 의도대로 동작하는지가 핵심이라 실 Postgres로 검증한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, KopisOrderQueryRepositoryImpl.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("KopisOrderQueryRepositoryImpl — 추출 범위/집계 쿼리 검증")
class KopisOrderQueryRepositoryImplTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private KopisOrderQueryRepositoryImpl kopisOrderQueryRepository;

    private Member member;
    private Member creatorMember;
    private Performance performance;
    private TicketDate ticketDate;

    private static final LocalDateTime TARGET_DAY_START = LocalDateTime.of(2026, 3, 10, 0, 0);
    private static final LocalDateTime TARGET_DAY_END = LocalDateTime.of(2026, 3, 11, 0, 0);

    @BeforeEach
    void setUp() {
        member = persistMember("buyer@test.com");
        creatorMember = persistMember("creator@test.com");
        performance = persistPerformance();
        ticketDate = em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance))
                .enableDate(LocalDateTime.of(2026, 4, 1, 19, 0))
                .amountLeft(50L)
                .build());
    }

    @Test
    @DisplayName("getOrderIdRange — paidAt/cancelAt이 구간 밖인 주문과 PENDING은 제외하고 min/max를 구한다")
    void getOrderIdRange_onlyCountsOrdersWithEventInRange() {
        Order outOfRange = persistOrder(TicketOrderStatus.SUCCESS);
        outOfRange.updatePaidAt(TARGET_DAY_START.minusDays(1));

        Order pending = persistOrder(TicketOrderStatus.PENDING); // paidAt 자체가 없음

        Order paidInRange = persistOrder(TicketOrderStatus.SUCCESS);
        paidInRange.updatePaidAt(TARGET_DAY_START.plusHours(10));

        Order cancelledInRange = persistOrder(TicketOrderStatus.SUCCESS);
        cancelledInRange.updatePaidAt(TARGET_DAY_START.minusDays(2));
        cancelledInRange.recordPaidAmount(10_000L);
        cancelledInRange.cancelOrder(TARGET_DAY_START.plusHours(5), 10_000L);

        em.flush();
        em.clear();

        IdRange range = kopisOrderQueryRepository.getOrderIdRange(TARGET_DAY_START, TARGET_DAY_END);

        Long expectedMin = Math.min(paidInRange.getOrderId(), cancelledInRange.getOrderId());
        Long expectedMax = Math.max(paidInRange.getOrderId(), cancelledInRange.getOrderId());
        assertThat(range.getMinId()).isEqualTo(expectedMin);
        assertThat(range.getMaxId()).isEqualTo(expectedMax);
        assertThat(outOfRange.getOrderId()).isNotIn(range.getMinId(), range.getMaxId());
        assertThat(pending.getOrderId()).isNotIn(range.getMinId(), range.getMaxId());
    }

    @Test
    @DisplayName("getOrderIdRange — 대상이 없으면 min/max 모두 null")
    void getOrderIdRange_noTarget_returnsNulls() {
        em.flush();
        em.clear();

        IdRange range = kopisOrderQueryRepository.getOrderIdRange(TARGET_DAY_START, TARGET_DAY_END);

        assertThat(range.getMinId()).isNull();
        assertThat(range.getMaxId()).isNull();
    }

    @Test
    @DisplayName("getAggregates — 결제 1건(티켓 2장)+취소 1건(티켓 3장)이면 티켓 장수 기준으로 집계된다")
    void getAggregates_sumsPaidAndCancelledCountsSeparately() {
        Order paid = persistOrder(TicketOrderStatus.SUCCESS);
        paid.updatePaidAt(TARGET_DAY_START.plusHours(2));
        paid.recordPaidAmount(15_000L);
        persistPurchaseLog(paid, 7_500L, 2L);

        Order cancelled = persistOrder(TicketOrderStatus.SUCCESS);
        cancelled.updatePaidAt(TARGET_DAY_START.minusDays(3));
        cancelled.recordPaidAmount(20_000L);
        TicketPurChaseLog cancelledLog = persistPurchaseLog(cancelled, 10_000L, 2L); // 원래 2장 구매
        cancelled.cancelOrder(TARGET_DAY_START.plusHours(9), 20_000L);
        // 실제 취소 흐름(PaymentTransactionService#confirmCancel)이 재고 복원을 위해 count를 0으로
        // 리셋하는 것을 그대로 재현 — originalCount는 이 호출 이후에도 그대로 2로 남아야 한다.
        cancelledLog.updateCount(0L);

        em.flush();
        em.clear();

        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                performance.getId(), performance.getId(), TARGET_DAY_START, TARGET_DAY_END);

        assertThat(rows).hasSize(1);
        OrderAggregateRow row = rows.get(0);
        assertThat(row.performanceId()).isEqualTo(performance.getId());
        assertThat(row.ticketDateId()).isEqualTo(ticketDate.getId());
        assertThat(row.ntssViewingCo()).isEqualTo(2L); // 티켓 장수(originalCount), 주문 건수(1) 아님
        assertThat(row.canclViewingCo()).isEqualTo(2L); // count가 0으로 리셋돼도 originalCount로 정확히 집계
        assertThat(row.ntssSmAmount()).isEqualTo(15_000L);
        assertThat(row.canclSmAmount()).isEqualTo(20_000L); // 운영정책상 취소결제금액 = 예매금액(originalPaidAmount)
    }

    @Test
    @DisplayName("getAggregates — 같은 주문이 같은 날 결제+취소되면 예매/취소 양쪽 집계에 모두 반영된다")
    void getAggregates_paidAndCancelledSameDay_countsBothSides() {
        Order order = persistOrder(TicketOrderStatus.SUCCESS);
        order.updatePaidAt(TARGET_DAY_START.plusHours(2));
        order.recordPaidAmount(9_000L);
        TicketPurChaseLog log = persistPurchaseLog(order, 9_000L, 1L);
        order.cancelOrder(TARGET_DAY_START.plusHours(10), 9_000L); // 같은 날 안에 취소까지 확정
        log.updateCount(0L); // 재고 복원 처리로 리셋된 상태 재현

        em.flush();
        em.clear();

        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                performance.getId(), performance.getId(), TARGET_DAY_START, TARGET_DAY_END);

        assertThat(rows).hasSize(1);
        OrderAggregateRow row = rows.get(0);
        // paidAt/cancelAt이 둘 다 같은 구간 안이라 KopisTicketExtractionService가 ticketList에
        // "1"/"2" 행을 둘 다 보고하는 것과 일관되게, dailysum도 양쪽 집계에 둘 다 반영돼야 한다
        // (그래야 ticketList 합계와 KOPIS 1021 검증이 어긋나지 않는다).
        assertThat(row.ntssViewingCo()).isEqualTo(1L);
        assertThat(row.ntssSmAmount()).isEqualTo(9_000L);
        assertThat(row.canclViewingCo()).isEqualTo(1L);
        assertThat(row.canclSmAmount()).isEqualTo(9_000L);
    }

    @Test
    @DisplayName("getAggregates — performance_id 범위를 벗어난 공연은 집계에서 제외된다")
    void getAggregates_excludesPerformanceOutsideIdRange() {
        Order paid = persistOrder(TicketOrderStatus.SUCCESS);
        paid.updatePaidAt(TARGET_DAY_START.plusHours(1));
        paid.recordPaidAmount(10_000L);
        em.flush();
        em.clear();

        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                performance.getId() + 1, performance.getId() + 100, TARGET_DAY_START, TARGET_DAY_END);

        assertThat(rows).isEmpty();
    }

    @Test
    @DisplayName("삭제(soft delete)된 공연도 ID 범위와 집계에 포함된다 — ticketList와 대상이 같아야 1021에 안 걸린다")
    void deletedPerformance_isIncludedInRangeAndAggregates() {
        Order paid = persistOrder(TicketOrderStatus.SUCCESS);
        paid.updatePaidAt(TARGET_DAY_START.plusHours(1));
        paid.recordPaidAmount(10_000L);
        persistPurchaseLog(paid, 10_000L, 1L);
        performance.updateDeleted(); // deleted=true
        em.flush();
        em.clear();

        IdRange range = kopisOrderQueryRepository.getPerformanceIdRange();
        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                performance.getId(), performance.getId(), TARGET_DAY_START, TARGET_DAY_END);

        assertThat(range.getMinId()).isLessThanOrEqualTo(performance.getId());
        assertThat(range.getMaxId()).isGreaterThanOrEqualTo(performance.getId());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).ntssViewingCo()).isEqualTo(1L);
        assertThat(rows.get(0).ntssSmAmount()).isEqualTo(10_000L);
    }

    @Test
    @DisplayName("KOPIS 전송 off 공연과 KOPIS에서 받아온 공연(kopisId 있음)의 주문은 ID 범위와 집계에서 제외된다")
    void sendOffAndKopisImportedPerformances_areExcluded() {
        Performance sendOff = persistPerformance(null, false);
        Performance kopisImported = persistPerformance("KOPIS-" + UUID.randomUUID(), true);
        TicketDate sendOffDate = persistTicketDate(sendOff);
        TicketDate importedDate = persistTicketDate(kopisImported);
        Order target = persistPaidOrder(performance, ticketDate, TARGET_DAY_START.plusHours(1), 10_000L);
        persistPaidOrder(sendOff, sendOffDate, TARGET_DAY_START.plusHours(2), 10_000L);
        persistPaidOrder(kopisImported, importedDate, TARGET_DAY_START.plusHours(3), 10_000L);
        em.flush();
        em.clear();

        IdRange range = kopisOrderQueryRepository.getOrderIdRange(TARGET_DAY_START, TARGET_DAY_END);
        Long minPerfId = Math.min(performance.getId(), Math.min(sendOff.getId(), kopisImported.getId()));
        Long maxPerfId = Math.max(performance.getId(), Math.max(sendOff.getId(), kopisImported.getId()));
        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                minPerfId, maxPerfId, TARGET_DAY_START, TARGET_DAY_END);

        assertThat(range.getMinId()).isEqualTo(target.getOrderId());
        assertThat(range.getMaxId()).isEqualTo(target.getOrderId());
        assertThat(rows).extracting(OrderAggregateRow::performanceId).containsExactly(performance.getId());
    }

    @Test
    @DisplayName("getAggregates — 회차 테이블이 아니라 주문의 회차 id·회차일 스냅샷으로 묶는다(ticketList의 prfDt와 같은 값)")
    void getAggregates_groupsByOrderSnapshotColumns() {
        Order first = persistPaidOrder(performance, ticketDate, TARGET_DAY_START.plusHours(1), 10_000L);
        Order second = persistPaidOrder(performance, ticketDate, TARGET_DAY_START.plusHours(2), 20_000L);
        LocalDateTime snapshot = first.getEnableDate();
        em.flush();
        // 회차 원본 날짜가 바뀌어도 집계는 주문에 저장된 스냅샷을 써야 ticketList(order.getEnableDate())와 맞는다
        em.getEntityManager().createNativeQuery("UPDATE ticket_date SET enable_date = enable_date + INTERVAL '1 day' WHERE id = ?1")
                .setParameter(1, ticketDate.getId())
                .executeUpdate();
        em.clear();

        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                performance.getId(), performance.getId(), TARGET_DAY_START, TARGET_DAY_END);

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.ticketDateId()).isEqualTo(ticketDate.getId());
            assertThat(row.enableDate()).isEqualTo(snapshot);
            assertThat(row.ntssViewingCo()).isEqualTo(2L);
            assertThat(row.ntssSmAmount()).isEqualTo(30_000L);
        });
        assertThat(second.getEnableDate()).isEqualTo(snapshot);
    }

    @Test
    @DisplayName("0원 주문(무료/100% 할인)도 전송 대상에 포함된다")
    void freeOrder_isIncluded() {
        Order free = persistPaidOrder(performance, ticketDate, TARGET_DAY_START.plusHours(1), 0L);
        em.flush();
        em.clear();

        IdRange range = kopisOrderQueryRepository.getOrderIdRange(TARGET_DAY_START, TARGET_DAY_END);
        List<OrderAggregateRow> rows = kopisOrderQueryRepository.getAggregates(
                performance.getId(), performance.getId(), TARGET_DAY_START, TARGET_DAY_END);

        assertThat(range.getMinId()).isEqualTo(free.getOrderId());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).ntssViewingCo()).isEqualTo(1L);
        assertThat(rows.get(0).ntssSmAmount()).isZero();
    }

    private TicketPurChaseLog persistPurchaseLog(Order order, Long unitPrice, Long count) {
        return em.persist(TicketPurChaseLog.builder()
                .order(order)
                .unitPrice(unitPrice)
                .ticketType(TicketType.NORMAL)
                .count(count)
                .build());
    }

    private Order persistOrder(TicketOrderStatus status) {
        return em.persist(Order.builder()
                .member(member)
                .paymentKey("pk-" + UUID.randomUUID())
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build());
    }

    private Member persistMember(String email) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    /** 기본 픽스처 — 창작자가 직접 등록하고 KOPIS 전송을 켠 공연(배치 대상). */
    private Performance persistPerformance() {
        return persistPerformance(null, true);
    }

    private Performance persistPerformance(String kopisId, boolean kopisSendEnabled) {
        Performance perf = Performance.builder()
                .kopisId(kopisId)
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .member(creatorMember)
                .build();
        perf.updateKopisSendInfo(kopisSendEnabled, null, null, null);
        return em.persist(perf);
    }

    private Order persistPaidOrder(Performance perf, TicketDate td, LocalDateTime paidAt, long paidAmount) {
        Order order = em.persist(Order.builder()
                .member(member)
                .paymentKey("pk-" + UUID.randomUUID())
                .performance(perf)
                .ticketDate(td)
                .ticketOrderStatus(TicketOrderStatus.SUCCESS)
                .build());
        order.updatePaidAt(paidAt);
        order.recordPaidAmount(paidAmount);
        persistPurchaseLog(order, paidAmount, 1L);
        return order;
    }

    private TicketDate persistTicketDate(Performance perf) {
        return em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), perf))
                .enableDate(LocalDateTime.of(2026, 4, 1, 19, 0))
                .amountLeft(50L)
                .build());
    }
}
