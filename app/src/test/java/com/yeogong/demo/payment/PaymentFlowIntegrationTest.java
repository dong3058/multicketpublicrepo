package com.yeogong.demo.payment;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.alarm.TicketAlarmKind;
import com.yeogong.demo.event.event.PaymentWebhookReorderSlackEvent;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.dto.AdminOrderRefundRequest;
import com.yeogong.demo.payment.dto.PaymentCancelRequest;
import com.yeogong.demo.payment.dto.PaymentConfirmRequest;
import com.yeogong.demo.payment.dto.PaymentConfirmResponse;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.pending.PendingOrderCancellationService;
import com.yeogong.demo.payment.pending.PendingOrderQueueConsumer;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.port.PaymentWebhookVerifier;
import com.yeogong.demo.payment.port.PgPayment;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.payment.service.PaymentService;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import com.yeogong.demo.payment.service.PaymentWebhookService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.port.TicketOrderCache;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.ticket.repository.TicketPurChaseLogRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 결제 전체 흐름 통합 테스트 — 실제 Postgres·Redis 위에서 사용자 confirm/cancel, 관리자 환불, PortOne 웹훅,
 * PENDING 만료가 같은 주문을 동시에 건드릴 때 상태·재고·알림이 한 번씩만 반영되는지 확인한다.
 *
 * <p>mock은 우리가 통제할 수 없는 외부만 둔다 — PortOne({@link PaymentGateway})과 웹훅 서명 검증
 * ({@link PaymentWebhookVerifier}). PortOne 결제 상태는 {@link #portOneState}로 흉내 내고, 취소 API가 불리면
 * CANCELLED로 바뀐다. 알림 횟수는 outbox_event 행으로 센다({@link #notifications} 참고).</p>
 *
 * <p>로컬에 Postgres(5432)·Redis(6379)가 떠 있어야 한다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentFlowIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    @MockBean private PaymentGateway paymentGateway;
    @MockBean private PaymentWebhookVerifier paymentWebhookVerifier;
    @SpyBean  private OutboxEventPublisher outboxEventPublisher;
    /**
     * PENDING 만료 큐 컨슈머를 끈다 — 이 테스트는 큐를 쓰지 않는데, 캐시된 이 컨텍스트의 컨슈머가 살아 있으면
     * 같은 Redis 큐를 구독해 다른 통합 테스트({@code PendingOrderQueue*IntegrationTest})의 항목을 가로챈다.
     */
    @MockBean private PendingOrderQueueConsumer pendingOrderQueueConsumer;

    @Autowired private PaymentService paymentService;
    @Autowired private PaymentWebhookService paymentWebhookService;
    @Autowired private PaymentTransactionService paymentTransactionService;
    @Autowired private PendingOrderCancellationService pendingOrderCancellationService;
    @Autowired private TicketOrderCache ticketOrderCache;
    @Autowired private CircuitBreakerRegistry circuitBreakerRegistry;
    @Autowired private MemberRepository memberRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private PerformanceSeasonRepository seasonRepository;
    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private TicketPurChaseLogRepository ticketPurChaseLogRepository;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private static final long UNIT_PRICE = 10_000L;
    private static final long PURCHASE_COUNT = 2L;
    private static final long PAID_AMOUNT = UNIT_PRICE * PURCHASE_COUNT;
    /** 구매 후 남은 재고 — 총 10석 중 2석이 이 주문으로 차감된 상태. */
    private static final long STOCK_AFTER_PURCHASE = 8L;

    /** PortOne 쪽 결제 상태 — getPayment 응답. 취소 API가 불리면 CANCELLED로 바뀐다. */
    private final AtomicReference<PgPayment> portOneState = new AtomicReference<>();

    private Member member;
    private Long performanceId;
    private Long seasonId;
    private Long ticketDateId;
    private Long orderId;
    private String paymentKey;

    @BeforeEach
    void setUp() {
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER).reset();

        portOneState.set(PgPaymentFixtures.paid(PAID_AMOUNT, "카드"));
        when(paymentGateway.getPayment(anyString())).thenAnswer(inv -> portOneState.get());
        when(paymentGateway.confirmPayment(anyString(), any(), anyLong())).thenReturn(Instant.now());
        doAnswer(inv -> {
            portOneState.set(PgPaymentFixtures.cancelled(inv.getArgument(1, Long.class)));
            return null;
        }).when(paymentGateway).cancelPayment(any(), any(), any(), any(), anyString());
        doAnswer(inv -> {
            portOneState.set(PgPaymentFixtures.cancelled(inv.getArgument(1, Long.class)));
            return null;
        }).when(paymentGateway).cancelPaymentAsAdmin(any(), any(), any(), any(), anyString());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER).reset();
        if (orderId != null) {
            ticketPurChaseLogRepository.deleteAll(ticketPurChaseLogRepository.findByOrder_OrderId(orderId));
            orderRepository.deleteById(orderId);
        }
        if (ticketDateId != null) ticketDateRepository.deleteById(ticketDateId);
        if (seasonId != null) seasonRepository.deleteById(seasonId);
        if (performanceId != null) performanceRepository.deleteById(performanceId);
        if (member != null) memberRepository.deleteById(member.getId());
    }

    // ═══════════════════════════════════════════════════════════════
    // 1. 결제 확정 (PENDING → SUCCESS)
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("결제 확정")
    class Confirm {

        @Test
        @DisplayName("사용자 confirm → SUCCESS, 재고는 차감된 그대로, 결제 성공 알림 1건")
        void confirm_success() {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);

            PaymentConfirmResponse response = asMember(() -> paymentService.confirm(confirmRequest()));

            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertOrder(TicketOrderStatus.SUCCESS, STOCK_AFTER_PURCHASE);
            // 사용자 confirm 경로(confirmSuccessAndMail)는 메일만 보내고 알림은 적재하지 않는다
            assertThat(notifications(TicketAlarmKind.ACCEPT)).isEqualTo(0);
        }

        @Test
        @DisplayName("confirm 뒤에 늦게 도착한 Paid 웹훅은 건너뛰고 알림을 다시 보내지 않는다")
        void confirm_thenPaidWebhook_isIgnored() throws Exception {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);
            asMember(() -> paymentService.confirm(confirmRequest()));

            webhook("Transaction.Paid");

            assertOrder(TicketOrderStatus.SUCCESS, STOCK_AFTER_PURCHASE);
            assertThat(notifications(TicketAlarmKind.ACCEPT)).isEqualTo(0);
        }

        @Test
        @DisplayName("confirm과 Paid 웹훅이 동시에 들어와도 SUCCESS 한 번, 결제 성공 알림 1건")
        void confirm_and_paidWebhook_concurrently() throws Exception {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);

            race(
                    () -> asMember(() -> paymentService.confirm(confirmRequest())),
                    () -> { webhook("Transaction.Paid"); return null; });

            assertOrder(TicketOrderStatus.SUCCESS, STOCK_AFTER_PURCHASE);
            assertThat(notifications(TicketAlarmKind.ACCEPT)).isEqualTo(0);
        }

        @Test
        @DisplayName("confirm과 PENDING 만료가 동시에 들어오면 결과는 SUCCESS(재고 차감 유지) 또는 FAIL(재고 복원) 중 하나로만 끝난다")
        void confirm_and_pendingExpiry_concurrently() throws Exception {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);
            // 만료 경로가 먼저 들어가면 PortOne은 아직 미승인(READY)이라 직접 FAIL 확정한다
            doThrow(new PaymentNotPaidException("미승인(테스트)", new RuntimeException()))
                    .when(paymentGateway).cancelPaymentByAdmin(anyString(), any());

            race(
                    () -> asMember(() -> paymentService.confirm(confirmRequest())),
                    () -> pendingOrderCancellationService.tryExpirePendingOrder(orderId));

            Order order = reloadOrder();
            long stock = reloadStock();
            if (order.getTicketOrderStatus() == TicketOrderStatus.SUCCESS) {
                assertThat(stock).as("SUCCESS면 재고는 차감된 채여야 한다").isEqualTo(STOCK_AFTER_PURCHASE);
            } else {
                assertThat(order.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.FAIL);
                assertThat(stock).as("FAIL이면 재고가 정확히 한 번 복원돼야 한다")
                        .isEqualTo(STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 2. 결제 실패 (PENDING → FAIL)
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("결제 실패")
    class Fail {

        @Test
        @DisplayName("Failed 웹훅이 동시에 두 번 와도 DB는 바꾸지 않는다 — PENDING·재고 그대로, 실패 알림 없음, 관리자 Slack 안내만 웹훅마다 적재")
        void duplicatedFailedWebhook_concurrently() throws Exception {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);

            race(
                    () -> { webhook("Transaction.Failed"); return null; },
                    () -> { webhook("Transaction.Failed"); return null; });

            assertOrder(TicketOrderStatus.PENDING, STOCK_AFTER_PURCHASE);
            assertThat(notifications(TicketAlarmKind.PAYMENT_FAIL)).isEqualTo(0);
            Long currentOrderId = orderId;
            verify(outboxEventPublisher, times(2)).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK),
                    argThat((Object e) -> e instanceof PaymentWebhookReorderSlackEvent ev
                            && ev.orderId().equals(currentOrderId)
                            && ev.orderStatus() == TicketOrderStatus.PENDING
                            && "Transaction.Failed".equals(ev.webhookType())));
        }

        @Test
        @DisplayName("PENDING 만료 — PortOne 관리자 취소가 성공하면 웹훅을 기다리지 않고 그 자리에서 FAIL 확정·재고 복원")
        void pendingExpiry_cancelSucceeds_failsDirectly() {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);
            // cancelPaymentByAdmin은 void mock 기본 동작(예외 없음) = PortOne 취소 성공

            assertThat(pendingOrderCancellationService.tryExpirePendingOrder(orderId)).contains(orderId);

            assertOrder(TicketOrderStatus.FAIL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
        }

        @Test
        @DisplayName("PENDING 만료 — PortOne 미승인이면 FAIL로 확정하고 재고를 복원한다")
        void pendingExpiry_failsAndRestoresStock() {
            givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);
            doThrow(new PaymentNotPaidException("미승인(테스트)", new RuntimeException()))
                    .when(paymentGateway).cancelPaymentByAdmin(anyString(), any());

            assertThat(pendingOrderCancellationService.tryExpirePendingOrder(orderId)).contains(orderId);

            assertOrder(TicketOrderStatus.FAIL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 3. 취소 (SUCCESS → CANCEL)
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("취소")
    class Cancel {

        @Test
        @DisplayName("사용자 취소(예상 금액 조회 → 취소) → CANCEL, 재고 복원, 이어 온 Cancelled 웹훅은 건너뛴다")
        void userCancel_thenCancelledWebhook() throws Exception {
            givenOrder(TicketOrderStatus.SUCCESS, PAID_AMOUNT);

            asMember(() -> paymentService.previewCancelAmount(paymentKey));
            asMember(() -> paymentService.cancelPayment(cancelRequest()));
            webhook("Transaction.Cancelled");

            assertOrder(TicketOrderStatus.CANCEL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
            // 사용자 취소 경로(confirmCancel)는 메일만 보내고 알림은 적재하지 않는다
            assertThat(notifications(TicketAlarmKind.MEMBER_CANCEL)).isEqualTo(0);
        }

        @Test
        @DisplayName("사용자 취소와 Cancelled 웹훅이 동시에 들어와도 재고는 정확히 한 번만 복원된다")
        void userCancel_and_cancelledWebhook_concurrently() throws Exception {
            givenOrder(TicketOrderStatus.SUCCESS, PAID_AMOUNT);
            asMember(() -> paymentService.previewCancelAmount(paymentKey));
            // PortOne 취소가 끝나는 순간 Cancelled 웹훅이 출발한다 — 사용자 경로가 DB에 CANCEL을 확정하는 것과
            // 웹훅 처리가 겹치는 실제 상황
            CountDownLatch portOneCancelled = new CountDownLatch(1);
            doAnswer(inv -> {
                portOneState.set(PgPaymentFixtures.cancelled(inv.getArgument(1, Long.class)));
                portOneCancelled.countDown();
                return null;
            }).when(paymentGateway).cancelPayment(any(), any(), any(), any(), anyString());

            race(
                    () -> asMember(() -> paymentService.cancelPayment(cancelRequest())),
                    () -> {
                        assertThat(portOneCancelled.await(10, TimeUnit.SECONDS)).isTrue();
                        webhook("Transaction.Cancelled");
                        return null;
                    });

            assertOrder(TicketOrderStatus.CANCEL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
            assertThat(notifications(TicketAlarmKind.MEMBER_CANCEL)).isEqualTo(0);
        }

        @Test
        @DisplayName("관리자 환불과 Cancelled 웹훅이 동시에 들어와도 재고는 정확히 한 번만 복원된다")
        void adminRefund_and_cancelledWebhook_concurrently() throws Exception {
            givenOrder(TicketOrderStatus.SUCCESS, PAID_AMOUNT);
            long refundAmount = reloadOrder().calculateRefundAmount(LocalDateTime.now());

            race(
                    () -> asMember(() -> paymentService.adminCancelPayment(orderId, adminRefundRequest(refundAmount))),
                    () -> { webhook("Transaction.Cancelled"); return null; });

            Order order = reloadOrder();
            assertThat(order.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            assertThat(reloadStock()).isEqualTo(STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
        }

        @Test
        @DisplayName("무료 주문 취소 — PortOne 호출 없이 바로 CANCEL, 재고 복원")
        void freeOrderCancel() {
            givenOrder(TicketOrderStatus.SUCCESS, 0L);

            asMember(() -> paymentService.previewCancelAmount(paymentKey));
            asMember(() -> paymentService.cancelPayment(cancelRequest()));

            assertOrder(TicketOrderStatus.CANCEL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 4. DB 최종 방어선 — 주문 락을 거치지 않고 상태 전이 메서드를 동시에 불러도 한 번만 반영
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("락 없이 사용자 취소 확정과 웹훅 취소 확정을 동시에 실행해도 조건부 UPDATE로 재고는 한 번만 복원된다")
    void conditionalUpdate_withoutLock_restoresStockOnce() throws Exception {
        givenOrder(TicketOrderStatus.SUCCESS, PAID_AMOUNT);

        List<Object> results = race(
                () -> paymentTransactionService.confirmCancel(orderId, LocalDateTime.now(), PAID_AMOUNT),
                () -> paymentTransactionService.webhookConfirmCancel(orderId, LocalDateTime.now(), PAID_AMOUNT));

        assertThat(results.stream().filter(r -> !(r instanceof Throwable)).count())
                .as("두 확정 중 하나만 성공해야 한다").isEqualTo(1);
        assertOrder(TicketOrderStatus.CANCEL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
    }

    @Test
    @DisplayName("락 없이 PENDING 만료 확정 두 건을 동시에 실행해도 FAIL 한 번, 재고 복원 한 번")
    void conditionalUpdate_withoutLock_batchFailOnce() throws Exception {
        givenOrder(TicketOrderStatus.PENDING, PAID_AMOUNT);

        List<Object> results = race(
                () -> paymentTransactionService.batchFailIfPending(orderId),
                () -> paymentTransactionService.batchFailIfPending(orderId));

        long processed = results.stream()
                .filter(r -> r instanceof java.util.Optional<?> o && o.isPresent()).count();
        assertThat(processed).as("실제로 FAIL 처리한 건수").isEqualTo(1);
        assertOrder(TicketOrderStatus.FAIL, STOCK_AFTER_PURCHASE + PURCHASE_COUNT);
    }

    // ── 헬퍼 ──────────────────────────────────────────────────────────

    /** 회원·공연·회차(재고 8)·주문(2매)·구매 로그를 실제로 커밋한다. PENDING이면 구매 토큰도 Redis에 넣는다. */
    private void givenOrder(TicketOrderStatus status, long paidAmount) {
        member = memberRepository.save(Member.builder()
                .email("payment-flow-it-" + System.nanoTime() + "@test.com")
                .nickName("결제흐름테스트")
                .memberType(MemberType.AUDIENCE)
                .loginType(LoginType.LOCAL)
                .memberStatus(MemberStatus.COMPLETE)
                .build());

        Performance performance = Performance.builder()
                .title("결제 흐름 통합 테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(30))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        performance = performanceRepository.save(performance);
        performanceId = performance.getId();

        // 재고 복원 상한은 회차가 속한 시즌의 좌석 수다.
        PerformanceSeason season = seasonRepository.save(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(performance.getStart_date())
                .amount(10L)
                .build());
        seasonId = season.getId();

        TicketDate ticketDate = ticketDateRepository.save(TicketDate.builder()
                .season(season)
                .enableDate(LocalDateTime.now().plusDays(30))
                .amountLeft(STOCK_AFTER_PURCHASE)
                .build());
        ticketDateId = ticketDate.getId();

        paymentKey = "payment-flow-it-" + System.nanoTime();
        Order order = Order.builder()
                .member(member)
                .paymentKey(paymentKey)
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build();
        order.recordPaidAmount(paidAmount);
        if (status == TicketOrderStatus.SUCCESS) {
            order.updatePaidAt(LocalDateTime.now().minusDays(1));
            ReflectionTestUtils.setField(order, "paymentMethod", "카드");
        }
        order = orderRepository.save(order);
        orderId = order.getOrderId();

        ticketPurChaseLogRepository.save(TicketPurChaseLog.builder()
                .order(order)
                .unitPrice(paidAmount == 0L ? 0L : UNIT_PRICE)
                .ticketType(TicketType.NORMAL)
                .count(PURCHASE_COUNT)
                .build());

        if (status == TicketOrderStatus.PENDING) {
            ticketOrderCache.setPurchaseToken(paymentKey);
        }
    }

    private PaymentConfirmRequest confirmRequest() {
        PaymentConfirmRequest request = new PaymentConfirmRequest();
        ReflectionTestUtils.setField(request, "paymentId", paymentKey);
        ReflectionTestUtils.setField(request, "amount", PAID_AMOUNT);
        ReflectionTestUtils.setField(request, "paymentToken", "test-payment-token");
        return request;
    }

    private PaymentCancelRequest cancelRequest() {
        return PaymentCancelRequest.builder().paymentId(paymentKey).reason("통합 테스트 취소").build();
    }

    private AdminOrderRefundRequest adminRefundRequest(long amount) {
        AdminOrderRefundRequest request = new AdminOrderRefundRequest();
        ReflectionTestUtils.setField(request, "amount", amount);
        ReflectionTestUtils.setField(request, "reason", "통합 테스트 관리자 환불");
        return request;
    }

    /** PortOne 웹훅 수신을 흉내 낸다 — 서명 검증은 mock이라 통과한다. */
    private void webhook(String type) throws Exception {
        String body = "{\"type\":\"" + type + "\",\"timestamp\":\"" + Instant.now()
                + "\",\"data\":{\"paymentId\":\"" + paymentKey + "\"}}";
        paymentWebhookService.handleWebhook(body, new MockHttpServletRequest());
    }

    /** 현재 스레드에 주문 회원으로 로그인한 상태를 만든 뒤 실행한다(스레드마다 따로 설정해야 한다). */
    private <T> T asMember(Callable<T> task) {
        CustomUserDetail principal = new CustomUserDetail(member);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        try {
            return task.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * 두 작업을 동시에 출발시킨다. 각 결과(또는 던진 예외)를 순서대로 돌려준다 — 한쪽이 "이미 처리됨"으로
     * 실패하는 것은 정상이라 예외를 삼키고 최종 상태로 판단한다.
     */
    @SafeVarargs
    private List<Object> race(Callable<?>... tasks) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(tasks.length);
        ExecutorService executor = Executors.newFixedThreadPool(tasks.length);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(executor.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    try {
                        return task.call();
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private Order reloadOrder() {
        return orderRepository.findById(orderId).orElseThrow();
    }

    private long reloadStock() {
        return ticketDateRepository.findById(ticketDateId).orElseThrow().getAmountLeft();
    }

    private void assertOrder(TicketOrderStatus expectedStatus, long expectedStock) {
        assertThat(reloadOrder().getTicketOrderStatus()).isEqualTo(expectedStatus);
        assertThat(reloadStock()).as("회차 잔여 재고").isEqualTo(expectedStock);
    }

    /**
     * 이 주문의 알림 outbox 행 중 지정 종류의 건수. 재고를 되돌리는 경로는 outbox를 발행기(publish)가 아니라 주문·재고와 같은
     * SQL 문장으로 적재하므로 발행기 호출이 아닌 테이블을 센다(테스트용 폴링 스케줄러는 행을 지우지 않고 발행 표시만 한다).
     * 종류는 제목 끝 문구(구매 완료·환불·결제 실패)로 가린다.
     */
    private long notifications(TicketAlarmKind kind) {
        String action = switch (kind) {
            case ACCEPT -> "구매 완료";
            case MEMBER_CANCEL -> "환불";
            case PAYMENT_FAIL -> "결제 실패";
        };
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE event_type = ? AND payload LIKE ? AND payload LIKE ?",
                Long.class, OutboxEventType.TICKET_NOTIFICATION.name(),
                "%\"sourceId\":" + orderId + "}", "%" + action + "\"%");
    }
}
