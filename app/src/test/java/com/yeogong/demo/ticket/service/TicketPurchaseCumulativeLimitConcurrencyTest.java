package com.yeogong.demo.ticket.service;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.payment.adapter.OrderPersistenceAdapter;
import com.yeogong.demo.payment.adapter.OrderStockJdbcAdapter;
import com.yeogong.demo.payment.repository.OrderAdvanceRepositoryImpl;
import com.yeogong.demo.performance.adapter.PerformancePersistenceAdapter;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.ticket.adapter.DiscountPersistenceAdapter;
import com.yeogong.demo.ticket.adapter.TicketDatePersistenceAdapter;
import com.yeogong.demo.ticket.adapter.TicketInfoPersistenceAdapter;
import com.yeogong.demo.ticket.adapter.TicketPurchaseLogPersistenceAdapter;
import com.yeogong.demo.ticket.repository.TicketDateJdbcRepository;
import com.yeogong.demo.ticket.repository.TicketInfoJdbcRepository;

import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.ticket.repository.TicketPurChaseLogRepository;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 회원 단위 락({@link MemberPurchaseLock}) + 회차 누적 매수 검사({@code createOrderAndDeduct})가 함께
 * 같은 회원의 동시 예매에서도 인당 최대 매수를 넘기지 않는지 real Postgres로 검증한다.
 *
 * <p>운영 호출부({@code TicketPurchaseService.purchase})와 같은 모양으로, 락 안에서 REQUIRES_NEW 트랜잭션을
 * 열고 커밋까지 마친 뒤 락을 푼다 — 다음 요청이 앞 요청의 커밋된 로그를 보고 누적 매수를 센다.</p>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TicketOrderTransactionService.class, MemberPurchaseLock.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class, JpaConfig.class,
        TicketDatePersistenceAdapter.class, TicketDateJdbcRepository.class,
        TicketInfoPersistenceAdapter.class, TicketInfoJdbcRepository.class,
        TicketPurchaseLogPersistenceAdapter.class, DiscountPersistenceAdapter.class, OrderStockJdbcAdapter.class,
        OrderPersistenceAdapter.class, OrderAdvanceRepositoryImpl.class,
        PerformancePersistenceAdapter.class, AdvancePerformanceRepository.class,
        FavoriteRepositoryAdvance.class, BlockRepositoryAdvance.class})
class TicketPurchaseCumulativeLimitConcurrencyTest {

    private static final String LIMIT_MESSAGE = "해당 회차의 인당 최대 예매 수량을 초과";

    @Autowired private TestEntityManager em;
    @Autowired private TicketOrderTransactionService ticketOrderTransactionService;
    @Autowired private MemberPurchaseLock memberPurchaseLock;
    @Autowired private OrderRepository orderRepository;
    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private TicketPurChaseLogRepository ticketPurChaseLogRepository;
    @Autowired private PlatformTransactionManager txManager;

    private TransactionTemplate txTemplate;

    @BeforeEach
    void setUp() {
        txTemplate = new TransactionTemplate(txManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ── 픽스처 헬퍼 (REQUIRES_NEW로 커밋 — 다른 스레드도 볼 수 있어야 함) ──────────

    private Member persistMember() {
        return txTemplate.execute(status -> {
            Member member = Member.builder()
                    .email("cumulative-" + UUID.randomUUID() + "@example.com")
                    .nickName("테스터")
                    .loginType(LoginType.LOCAL)
                    .memberType(MemberType.AUDIENCE)
                    .memberStatus(MemberStatus.COMPLETE)
                    .emailWhiteList(EmailWhiteList.NONE)
                    .build();
            member.updateContactInfo("테스터", "01012345678");
            return em.persist(member);
        });
    }

    private Performance persistPerformance(Integer maxPerPerson) {
        return txTemplate.execute(status -> {
            Performance perf = Performance.builder()
                    .title("누적 매수 동시성 테스트 공연")
                    .venue_name("테스트 극장")
                    .area("서울특별시")
                    .build();
            perf.updateInquiryInfo(null, maxPerPerson);
            return em.persist(perf);
        });
    }

    private TicketDate persistTicketDate(Performance performance, long amountLeft) {
        return txTemplate.execute(status -> em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance))
                .enableDate(LocalDateTime.now().plusDays(7))
                .amountLeft(amountLeft)
                .build()));
    }

    private void persistTicketInfo(Performance performance) {
        txTemplate.execute(status -> em.persist(TicketInfo.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance))
                .ticketType(TicketType.NORMAL)
                .price(10_000L)
                .build()));
    }

    /** 이미 커밋된 기존 주문 + 그 구매 로그를 만든다. */
    private void persistExistingOrder(Member member, Performance performance, TicketDate ticketDate,
                                      TicketOrderStatus status, long count) {
        txTemplate.execute(tx -> {
            Order order = orderRepository.save(Order.builder()
                    .member(member)
                    .performance(performance)
                    .paymentKey("pk-" + UUID.randomUUID())
                    .ticketDate(ticketDate)
                    .ticketOrderStatus(status)
                    .build());
            return ticketPurChaseLogRepository.save(TicketPurChaseLog.builder()
                    .order(order)
                    .unitPrice(10_000L)
                    .ticketType(TicketType.NORMAL)
                    .count(count)
                    .build());
        });
    }

    private TicketPurchaseRequest buildRequest(Long ticketDateId, Long performanceId, long count) {
        TicketPurchaseItem item = new TicketPurchaseItem();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", count);

        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId", ticketDateId);
        ReflectionTestUtils.setField(req, "performanceId", performanceId);
        ReflectionTestUtils.setField(req, "ticketItems", List.of(item));
        return req;
    }

    /** 운영 호출부와 같은 모양 — 락 안에서 트랜잭션을 열고 커밋한 뒤 락을 푼다. */
    private void purchaseWithLock(Member member, TicketDate ticketDate, Performance performance, long count) {
        memberPurchaseLock.executeWithLock(member.getId(), () -> txTemplate.execute(status ->
                ticketOrderTransactionService.createOrderAndDeduct(
                        member, ticketDate, performance, Map.of(TicketType.NORMAL, 10_000L),
                        buildRequest(ticketDate.getId(), performance.getId(), count), ReservationChannel.WEB)));
    }

    private long activeReservedCount(Member member, TicketDate ticketDate) {
        return txTemplate.execute(status -> ticketPurChaseLogRepository.sumCountByMemberAndTicketDateAndStatusIn(
                member.getId(), ticketDate.getId(), List.of(TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS)));
    }

    private long amountLeft(TicketDate ticketDate) {
        return txTemplate.execute(status ->
                ticketDateRepository.findById(ticketDate.getId()).orElseThrow().getAmountLeft());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("최대 3매 공연에 같은 회원이 1매씩 6건 동시 예매 → 정확히 3건 성공, 3건은 한도 초과로 거절, 재고도 3매만 차감")
    void concurrentPurchases_sameMember_neverExceedLimit() throws InterruptedException {
        final int threadCount = 6;
        Member member = persistMember();
        Performance performance = persistPerformance(3);
        TicketDate ticketDate = persistTicketDate(performance, 50L);
        persistTicketInfo(performance);

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger limitBlockedCount = new AtomicInteger();
        List<Exception> otherFailures = new CopyOnWriteArrayList<>();

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    purchaseWithLock(member, ticketDate, performance, 1L);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    if (e.getMessage() != null && e.getMessage().contains(LIMIT_MESSAGE)) {
                        limitBlockedCount.incrementAndGet();
                    } else {
                        otherFailures.add(e);
                    }
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean finished = doneLatch.await(20, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(finished).as("모든 스레드가 제한 시간 내 완료되어야 함").isTrue();
        assertThat(otherFailures).as("한도 초과 이외의 예외는 없어야 함: %s", otherFailures).isEmpty();
        assertThat(successCount.get()).isEqualTo(3);
        assertThat(limitBlockedCount.get()).isEqualTo(threadCount - 3);
        assertThat(activeReservedCount(member, ticketDate)).as("누적 예매 매수").isEqualTo(3L);
        assertThat(amountLeft(ticketDate)).as("거절된 요청은 재고를 건드리지 않아야 함").isEqualTo(47L);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("PENDING 1매 + SUCCESS 1매가 이미 있는 회원(최대 3매) → 1매 추가는 성공, 그다음 1매는 거절")
    void existingPendingAndSuccess_countedTogether() {
        Member member = persistMember();
        Performance performance = persistPerformance(3);
        TicketDate ticketDate = persistTicketDate(performance, 50L);
        persistTicketInfo(performance);
        persistExistingOrder(member, performance, ticketDate, TicketOrderStatus.PENDING, 1L);
        persistExistingOrder(member, performance, ticketDate, TicketOrderStatus.SUCCESS, 1L);

        purchaseWithLock(member, ticketDate, performance, 1L);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> purchaseWithLock(member, ticketDate, performance, 1L))
                .hasMessageContaining(LIMIT_MESSAGE)
                .hasMessageContaining("기존 예매 3매");
        assertThat(activeReservedCount(member, ticketDate)).isEqualTo(3L);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("FAIL/CANCEL 주문의 매수는 세지 않는다 — 최대 2매, 취소 2매·실패 2매가 있어도 2매 예매 성공")
    void failAndCancelOrders_notCounted() {
        Member member = persistMember();
        Performance performance = persistPerformance(2);
        TicketDate ticketDate = persistTicketDate(performance, 50L);
        persistTicketInfo(performance);
        persistExistingOrder(member, performance, ticketDate, TicketOrderStatus.CANCEL, 2L);
        persistExistingOrder(member, performance, ticketDate, TicketOrderStatus.FAIL, 2L);

        purchaseWithLock(member, ticketDate, performance, 2L);

        assertThat(activeReservedCount(member, ticketDate)).isEqualTo(2L);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("다른 회차의 예매 매수는 세지 않는다 — 회차 A에 2매(최대 2매)가 있어도 회차 B 2매 예매 성공")
    void otherTicketDate_notCounted() {
        Member member = persistMember();
        Performance performance = persistPerformance(2);
        TicketDate dateA = persistTicketDate(performance, 50L);
        TicketDate dateB = persistTicketDate(performance, 50L);
        persistTicketInfo(performance);
        persistExistingOrder(member, performance, dateA, TicketOrderStatus.SUCCESS, 2L);

        purchaseWithLock(member, dateB, performance, 2L);

        assertThat(activeReservedCount(member, dateB)).isEqualTo(2L);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("재고 부족 → 재고 차감이 맨 마지막이라도 앞서 저장한 주문·회원 스냅샷·구매 로그가 모두 롤백된다")
    void insufficientStock_rollsBackEarlierInserts() {
        Member member = persistMember();
        Performance performance = persistPerformance(null);
        TicketDate ticketDate = persistTicketDate(performance, 1L);
        persistTicketInfo(performance);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> purchaseWithLock(member, ticketDate, performance, 2L))
                .hasMessageContaining("잔여 티켓이 부족합니다");

        assertThat(countFor("SELECT COUNT(o) FROM Order o WHERE o.member.id = :memberId", member))
                .as("주문").isZero();
        assertThat(countFor("SELECT COUNT(s) FROM OrderMemberSnapshot s WHERE s.order.member.id = :memberId", member))
                .as("회원 스냅샷").isZero();
        assertThat(countFor("SELECT COUNT(l) FROM TicketPurChaseLog l WHERE l.order.member.id = :memberId", member))
                .as("구매 로그").isZero();
        assertThat(amountLeft(ticketDate)).as("재고는 그대로").isEqualTo(1L);
    }

    private long countFor(String jpql, Member member) {
        return txTemplate.execute(status -> em.getEntityManager()
                .createQuery(jpql, Long.class)
                .setParameter("memberId", member.getId())
                .getSingleResult());
    }
}
