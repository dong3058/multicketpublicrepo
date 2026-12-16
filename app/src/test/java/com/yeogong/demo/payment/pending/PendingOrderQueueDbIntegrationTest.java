package com.yeogong.demo.payment.pending;

import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.payment.service.PaymentClientService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.ticket.repository.TicketPurChaseLogRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * PENDING 주문 10분 만료 처리를 실제 Postgres + 실제 Redis(Redisson delayed queue)로 검증하는
 * 엔드투엔드 통합 테스트.
 *
 * <p>{@link PendingOrderQueueIntegrationTest}는 {@link PendingOrderCancellationService}를
 * mock으로 걷어내 Redis 파이프라인(적재→지연→소비)만 블랙박스로 검증한다. 이 테스트는 반대로 그
 * 서비스를 실제로 살려서 "실제 DB에 PENDING 주문을 만들고 → 실제 delayed queue에 적재 → 지연 만료 →
 * 컨슈머가 실제 DB row를 FAIL로 확정 + 재고를 복원"하는 전체 경로가 끊김 없이 이어지는지 확인한다.
 * PortOne(외부 PG사) 호출만 {@link PaymentClientService} mock으로 대체한다 — 로컬 인프라가 아니라
 * 우리가 통제할 수 없는 외부 서비스이기 때문이다.</p>
 *
 * <p>로컬에 Postgres(5432)·Redis(6379, docker-compose의 redis-stack)가 떠 있어야 한다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
// 이 컨텍스트의 큐 컨슈머가 캐시된 채 살아 있으면 다른 큐 통합 테스트의 항목을 가로채므로 클래스가 끝나면 닫는다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PendingOrderQueueDbIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    /** 유일하게 mock으로 남겨두는 협력자 — 외부 PG사(PortOne) 호출이라 로컬 인프라가 아니다. */
    @MockBean private PaymentGateway paymentClientService;

    @Autowired private PendingOrderQueueProducer pendingOrderQueueProducer;
    @Autowired private CircuitBreakerRegistry circuitBreakerRegistry;
    @Autowired private MemberRepository memberRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private PerformanceSeasonRepository seasonRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private TicketPurChaseLogRepository ticketPurChaseLogRepository;

    private static final long UNIT_PRICE = 10_000L;

    private Long memberId;
    private Long performanceId;
    private Long ticketDateId;
    private Long seasonId;
    private Long orderId;

    @BeforeEach
    void setUp() {
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER).reset();
    }

    @AfterEach
    void tearDown() {
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER).reset();

        if (orderId != null) {
            ticketPurChaseLogRepository.deleteAll(ticketPurChaseLogRepository.findByOrder_OrderId(orderId));
            orderRepository.deleteById(orderId);
        }
        if (ticketDateId != null) {
            ticketDateRepository.deleteById(ticketDateId);
        }
        if (seasonId != null) {
            seasonRepository.deleteById(seasonId);
        }
        if (performanceId != null) {
            performanceRepository.deleteById(performanceId);
        }
        if (memberId != null) {
            memberRepository.deleteById(memberId);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 1. 만료된 PENDING 주문 — 실제 DB에서 FAIL로 확정되고 재고가 복원된다
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("PortOne에 결제 기록이 없는 PENDING 주문이 만료되면, 실제 DB가 FAIL로 전환되고 재고가 복원된다")
    void expiredPendingOrder_isFailedInRealDb_andStockRestored() {
        // given: 실제 Postgres에 재고 5, 2장 구매한 PENDING 주문을 만든다
        long initialStock = 5L;
        long purchaseCount = 2L;
        setUpOrder(initialStock, purchaseCount, TicketOrderStatus.PENDING);

        // PortOne에 결제 기록 자체가 없는 상황(예: confirm 세션이 열리기 전 이탈) — 직접 FAIL 확정 경로
        doThrow(new PaymentRecordNotFoundException("결제건 없음(테스트)", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(anyString(), any());

        // when: 2초 지연으로 delayed queue에 적재 — 실제로 만료되면 컨슈머가 꺼내 처리한다
        pendingOrderQueueProducer.offer(orderId, 2, TimeUnit.SECONDS);

        // then: 폴링으로 실제 DB row가 FAIL로 바뀔 때까지 기다린다
        awaitUntil(Duration.ofSeconds(10), () -> {
            TicketOrderStatus status = orderRepository.findById(orderId).orElseThrow().getTicketOrderStatus();
            assertThat(status).isEqualTo(TicketOrderStatus.FAIL);
        });

        Order finalOrder = orderRepository.findById(orderId).orElseThrow();
        assertThat(finalOrder.getPaidAmount()).isEqualTo(0L);
        assertThat(finalOrder.getCancelAmount()).isEqualTo(purchaseCount * UNIT_PRICE);

        long finalStock = ticketDateRepository.findById(ticketDateId).orElseThrow().getAmountLeft();
        assertThat(finalStock)
                .as("재고는 구매 수량만큼 실제로 복원되어야 한다")
                .isEqualTo(initialStock + purchaseCount);
    }

    // ═══════════════════════════════════════════════════════════════
    // 2. 만료 전 이미 확정된 주문 — 실제 DB 재확인으로 건드리지 않는다
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("지연 만료 전 confirm()이 먼저 SUCCESS로 확정하면, 만료 시점에 재확인해 건드리지 않는다")
    void alreadyConfirmedBeforeExpiry_isNotTouchedByExpiredQueueItem() throws InterruptedException {
        // given: PENDING 주문을 만들고 짧은 지연으로 큐에 적재
        setUpOrder(5L, 1L, TicketOrderStatus.PENDING);
        pendingOrderQueueProducer.offer(orderId, 2, TimeUnit.SECONDS);

        // 지연이 만료되기 전, 실제 confirm() 성공을 흉내내 DB를 먼저 SUCCESS로 바꿔놓는다
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.confirmSuccess();
        orderRepository.saveAndFlush(order);

        // when: 큐 만료 후 컨슈머가 이 orderId를 꺼내 재확인을 시도할 시간을 준다
        Thread.sleep(4000);

        // then: 이미 SUCCESS이므로 PortOne 취소를 시도하지 않고, 상태도 그대로 SUCCESS다
        verifyNoInteractions(paymentClientService);
        TicketOrderStatus finalStatus = orderRepository.findById(orderId).orElseThrow().getTicketOrderStatus();
        assertThat(finalStatus).isEqualTo(TicketOrderStatus.SUCCESS);
    }

    // ── 헬퍼 ──────────────────────────────────────────────────────────

    /** Member/Performance/TicketDate/Order/TicketPurChaseLog를 실제로 커밋해 orderId 등 PK를 채운다. */
    private void setUpOrder(long initialStock, long purchaseCount, TicketOrderStatus status) {
        Member member = memberRepository.save(Member.builder()
                .email("pending-queue-db-test-" + System.nanoTime() + "@test.com")
                .nickName("만료큐DB테스트")
                .memberType(MemberType.AUDIENCE)
                .loginType(LoginType.LOCAL)
                .build());
        memberId = member.getId();

        Performance performance = Performance.builder()
                .title("만료 큐 DB 통합 테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(10))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        performance.updateTicketAmount(10L);
        performance = performanceRepository.save(performance);
        performanceId = performance.getId();

        // 재고 복원 상한은 회차가 속한 시즌의 좌석 수다.
        PerformanceSeason season = seasonRepository.save(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(performance.getStart_date())
                .ticketOpenDate(performance.getStart_date())
                .amount(10L)
                .build());
        seasonId = season.getId();

        TicketDate ticketDate = ticketDateRepository.save(TicketDate.builder()
                .performance(performance)
                .season(season)
                .enableDate(LocalDateTime.now().plusDays(10))
                .amountLeft(initialStock)
                .build());
        ticketDateId = ticketDate.getId();

        Order order = Order.builder()
                .member(member)
                .paymentKey("pending-queue-db-test-payment-" + System.nanoTime())
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build();
        order.recordPaidAmount(purchaseCount * UNIT_PRICE);
        order = orderRepository.save(order);
        orderId = order.getOrderId();

        ticketPurChaseLogRepository.save(TicketPurChaseLog.builder()
                .order(order)
                .unitPrice(UNIT_PRICE)
                .ticketType(TicketType.NORMAL)
                .count(purchaseCount)
                .build());
    }

    /**
     * Awaitility 없이 순수 Java로 polling — 타임아웃까지 100ms 간격으로 {@code assertion}을 재시도한다.
     * 마지막 실패는 그대로 던져 실패 원인을 남긴다.
     */
    private void awaitUntil(Duration timeout, Runnable assertion) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        AssertionError lastFailure;
        do {
            try {
                assertion.run();
                return;
            } catch (AssertionError e) {
                lastFailure = e;
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("대기 중 인터럽트", ie);
                }
            }
        } while (System.currentTimeMillis() < deadline);
        throw lastFailure;
    }
}
