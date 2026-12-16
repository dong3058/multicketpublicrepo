package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.PgPaymentFixtures;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.service.PortOnePaymentWebhookVerifier;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.event.event.PaymentWebhookReorderSlackEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.dto.PaymentCancelResult;
import com.yeogong.demo.payment.dto.WebHookDto;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.payment.exception.PaymentWebhookVerificationException;
import io.portone.sdk.server.webhook.WebhookVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link PaymentWebhookService} 단위 테스트 — PortOne 웹훅(handleWebhook)만 다룬다.
 * 사용자가 직접 호출하는 confirm/cancel/adminCancel은 {@link PaymentServiceTest} 참고.
 *
 * <h3>주문 락과 단위 테스트 환경</h3>
 * <p>{@code withWebhookLock}이 쓰는 {@link OrderStatusLock}은 JVM 메모리 락이라 목 없이 실제 객체를 넣는다.</p>
 *
 * <h3>paymentId ↔ orderId</h3>
 * <p>웹훅으로는 paymentId만 들어오므로 {@code orderPort.findOrderIdByPaymentKey}로 orderId를
 * 역조회한다. 반대 방향(orderId → paymentId)이 필요한 지점({@code PaymentService#resolvePaymentId})은
 * {@link PaymentService}에 위임돼 있으므로 이 테스트에서는 {@code paymentService}를 목으로 두고
 * 직접 스텁한다.</p>
 *
 * <h3>핵심 설계 원칙 검증</h3>
 * <ul>
 *   <li>웹훅 핸들러는 DB 상태별로 정확한 Transaction 서비스 메서드를 호출하고 멱등성을 보장한다.</li>
 *   <li>웹훅은 PortOne 관리자 취소를 요청하지 않는다 — PENDING 주문의 실패·불일치 정리는 만료 처리
 *       ({@code PendingOrderCancellationService})에 맡기고, 필요한 경우 관리자 Slack 안내만 적재한다.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentWebhookServiceTest {

    @Mock private PaymentTransactionService paymentTransactionService;
    @Mock private PaymentGateway       paymentClientService;
    @Mock private WebhookVerifier            webhookVerifier;
    @Mock private ObjectMapper               objectMapper;
    /** 기본(스텁 안 함)이면 void 메서드라 아무것도 안 던짐 — 서킷브레이커 CLOSED 상황과 동일하게 취급된다. */
    @Mock private PortOneAvailabilityGuard   portOneAvailabilityGuard;
    @Mock private OrderPort orderPort;
    @Mock private com.yeogong.demo.outbox.OutboxEventPublisher outboxEventPublisher;
    /** cancelPaymentByAdmin/resolvePaymentId 재사용 대상 — 실제 로직은 {@link PaymentServiceTest}가 검증한다. */
    @Mock private PaymentService             paymentService;

    private PaymentWebhookService paymentWebhookService;

    // ── 공통 픽스처 ──────────────────────────────────────────────────
    private static final Long   ORDER_ID       = 1L;
    private static final String PAYMENT_ID     = "order-test-payment-id";
    private static final Long   AMOUNT         = 50_000L;
    private static final Long   TICKET_DATE_ID = 1L;

    private Member mockMember;

    @BeforeEach
    void setUp() {
        paymentWebhookService = new PaymentWebhookService(
                paymentService, paymentTransactionService, paymentClientService,
                new PortOnePaymentWebhookVerifier(webhookVerifier), objectMapper,
                new OrderStatusLock(), portOneAvailabilityGuard, orderPort, outboxEventPublisher);
        mockMember = mock(Member.class);

        // paymentId ↔ orderId — 웹훅은 paymentId → orderId로 역조회하고(orderPort),
        // orderId → paymentId(PortOne 조회용)는 PaymentService.resolvePaymentId에 위임한다.
        when(orderPort.findOrderIdByPaymentKey(PAYMENT_ID)).thenReturn(Optional.of(ORDER_ID));
        when(paymentService.resolvePaymentId(ORDER_ID)).thenReturn(PAYMENT_ID);
    }

    // ── 공통 헬퍼 ────────────────────────────────────────────────────

    /** PortOne getPayment 조회 시 CancelledPayment(실제 취소 내역) 반환 스텁 — 웹훅 Cancelled 처리 공용 */
    private void stubPortOneCancelledPayment(long cancelledAmount) {
        when(paymentClientService.getPayment(anyString())).thenReturn(PgPaymentFixtures.cancelled(cancelledAmount));
    }

    /** PortOne getPayment 조회 시 PartialCancelledPayment(부분 취소 내역) 반환 스텁 — CancelledPayment와 형제 타입 */
    private void stubPortOnePartialCancelledPayment(long cancelledAmount) {
        when(paymentClientService.getPayment(anyString())).thenReturn(PgPaymentFixtures.partialCancelled(cancelledAmount));
    }

    /** PortOne getPayment 조회 시 PaidPayment(실제 결제 완료) 반환 스텁 — 웹훅 순서 역전 검증용 */
    private void stubPortOnePaidPayment(long amount) {
        when(paymentClientService.getPayment(anyString())).thenReturn(PgPaymentFixtures.paid(amount));
    }

    /** PaymentTransactionService의 ...AndNotify가 outbox로 발행하는 TICKET_NOTIFICATION 페이로드에
     * 필요한 order/performance/member를 채운 목 Order — 실제 outbox 발행 자체는
     * {@code PaymentTransactionServiceNotifyTest}가 검증하므로 여기서는 stub 반환값으로만 쓰인다. */
    private Order buildMockOrderForNotification() {
        Order order = mock(Order.class);
        when(order.getOrderId()).thenReturn(ORDER_ID);
        Performance performance = mock(Performance.class);
        when(performance.getId()).thenReturn(1L);
        when(order.getPerformance()).thenReturn(performance);
        when(order.getMember()).thenReturn(mockMember);
        return order;
    }

    /** 웹훅 수신 HttpServletRequest 목 */
    private HttpServletRequest buildMockWebhookRequest() {
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("webhook-id")).thenReturn("whid-test");
        when(req.getHeader("webhook-timestamp")).thenReturn("1234567890");
        when(req.getHeader("webhook-signature")).thenReturn("v1,test-sig");
        return req;
    }

    /** 웹훅 DTO 생성 */
    private WebHookDto buildWebhookDto(String type, String paymentId) {
        WebHookDto dto = new WebHookDto();
        WebHookDto.Data data = new WebHookDto.Data();
        ReflectionTestUtils.setField(data, "paymentId",     paymentId);
        ReflectionTestUtils.setField(data, "storeId",       "store-test");
        ReflectionTestUtils.setField(data, "transactionId", "tx-test");
        ReflectionTestUtils.setField(dto, "type",      type);
        ReflectionTestUtils.setField(dto, "timestamp", "2024-01-01T00:00:00Z");
        ReflectionTestUtils.setField(dto, "data",      data);
        return dto;
    }

    /**
     * objectMapper.readValue 스텁 헬퍼.
     *
     * <p>Mockito가 실제 메서드를 실행하지 않으므로 {@link JsonProcessingException}은
     * 런타임에 발생하지 않는다. try-catch는 컴파일러 요건 충족용이다.</p>
     */
    private void stubObjectMapper(WebHookDto dto) {
        try {
            when(objectMapper.readValue(anyString(), eq(WebHookDto.class))).thenReturn(dto);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Mockito intercepts — unreachable in practice", e);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  handleWebhook 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("handleWebhook — 웹훅 처리")
    class WebhookTests {

        /** Failed 웹훅이 DB 상태를 바꾸는 메서드를 하나도 부르지 않았는지 — 상태 조회(getOrderStatus)만 허용된다. */
        private void verifyNoOrderMutation() {
            verify(paymentTransactionService, never()).batchFailIfPendingAndNotify(anyLong());
            verify(paymentTransactionService, never()).batchFailIfPending(anyLong());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
            verify(paymentTransactionService, never()).confirmFail(anyLong());
            verify(paymentTransactionService, never())
                    .confirmSuccessAndNotify(anyLong(), any(), anyLong(), any());
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
            verify(paymentService, never()).cancelPaymentByAdmin(any(), any());
            verifyNoInteractions(paymentClientService);
        }

        @Test
        @DisplayName("Transaction.Failed — PENDING 주문 → DB 변경 없이 PAYMENT_WEBHOOK_REORDER_SLACK(PENDING·Transaction.Failed·서울 시각)만 적재")
        void webhook_transactionFailed_pendingOrder_publishesSlackOnly() throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Failed", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            org.mockito.ArgumentCaptor<PaymentWebhookReorderSlackEvent> captor =
                    org.mockito.ArgumentCaptor.forClass(PaymentWebhookReorderSlackEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), captor.capture());
            PaymentWebhookReorderSlackEvent event = captor.getValue();
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
            assertThat(event.orderStatus()).isEqualTo(TicketOrderStatus.PENDING);
            assertThat(event.webhookType()).isEqualTo("Transaction.Failed");
            assertThat(event.pgTimestamp()).isEqualTo("2024-01-01T09:00");
            assertThat(event.detectedAt()).isNotNull();
            verifyNoOrderMutation();
        }

        @Test
        @DisplayName("Transaction.Failed — 이미 FAIL/SUCCESS/CANCEL 등 PENDING이 아닌 주문 → Slack 미적재, DB 변경 없이 조용히 스킵")
        void webhook_transactionFailed_notPending_skipsWithoutSlack() throws PaymentWebhookVerificationException {
            for (TicketOrderStatus status : new TicketOrderStatus[]{
                    TicketOrderStatus.FAIL, TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL}) {
                clearInvocations(outboxEventPublisher, paymentTransactionService, paymentService, paymentClientService);
                // given
                stubObjectMapper(buildWebhookDto("Transaction.Failed", PAYMENT_ID));
                when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(status);

                // when
                paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

                // then
                verify(outboxEventPublisher, never()).publish(any(), any());
                verifyNoOrderMutation();
            }
        }

        @Test
        @DisplayName("Transaction.Failed — 주문 조회 실패(TicketException) → 예외 없이 건너뜀, Slack 미적재")
        void webhook_transactionFailed_orderLookupFails_skips() throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Failed", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenThrow(new TicketException("주문 없음"));

            // when / then
            assertThatCode(() -> paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest()))
                    .doesNotThrowAnyException();
            verify(outboxEventPublisher, never()).publish(any(), any());
            verifyNoOrderMutation();
        }

        @Test
        @DisplayName("Transaction.Cancelled — PENDING 상태 → confirmFail 호출 (결제 세션 만료 후처리)")
        void webhook_transactionCancelled_pendingStatus_confirmFail()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID))
                    .thenReturn(TicketOrderStatus.PENDING);
            PaymentCancelResult result = new PaymentCancelResult(TICKET_DATE_ID, 3L, buildMockOrderForNotification());
            when(paymentTransactionService.confirmFailAndNotify(ORDER_ID))
                    .thenReturn(result);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService).confirmFailAndNotify(ORDER_ID);
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — SUCCESS 상태 → PortOne CancelledPayment 조회 후 webhookConfirmCancel에 실제 취소금액 전달")
        void webhook_transactionCancelled_successStatus_webhookConfirmCancel()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID))
                    .thenReturn(TicketOrderStatus.SUCCESS);
            stubPortOneCancelledPayment(AMOUNT);
            PaymentCancelResult result = new PaymentCancelResult(TICKET_DATE_ID, 3L, buildMockOrderForNotification());
            when(paymentTransactionService.webhookConfirmCancelAndNotify(eq(ORDER_ID), any(), eq(AMOUNT)))
                    .thenReturn(result);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService)
                    .webhookConfirmCancelAndNotify(eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT));
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.PartialCancelled — Transaction.Cancelled와 동일한 핸들러로 라우팅되어 주문 전체가 CANCEL로 확정된다")
        void webhook_transactionPartialCancelled_routesToSameHandlerAsCancelled()
                throws PaymentWebhookVerificationException {
            // given: PortOne이 실제로 반환하는 타입은 PartialCancelledPayment(CancelledPayment와 형제 타입)
            stubObjectMapper(buildWebhookDto("Transaction.PartialCancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID))
                    .thenReturn(TicketOrderStatus.SUCCESS);
            stubPortOnePartialCancelledPayment(AMOUNT);
            PaymentCancelResult result = new PaymentCancelResult(TICKET_DATE_ID, 3L, buildMockOrderForNotification());
            when(paymentTransactionService.webhookConfirmCancelAndNotify(eq(ORDER_ID), any(), eq(AMOUNT)))
                    .thenReturn(result);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then — 부분 취소도 매수 단위로 나눠 처리하지 않고 전체 취소와 동일하게 webhookConfirmCancel을 탄다
            verify(paymentTransactionService)
                    .webhookConfirmCancelAndNotify(eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT));
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — PortOne에 결제건이 존재하지 않음 → 건너뜀, DB 미호출")
        void webhook_transactionCancelled_paymentRecordNotFound_skips()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID))
                    .thenReturn(TicketOrderStatus.SUCCESS);
            when(paymentClientService.getPayment(PAYMENT_ID))
                    .thenThrow(new PaymentRecordNotFoundException(
                            "결제 조회 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException()));

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — PortOne 응답이 CancelledPayment가 아님 → 건너뜀, DB 미호출")
        void webhook_transactionCancelled_unexpectedPaymentType_skips()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID))
                    .thenReturn(TicketOrderStatus.SUCCESS);
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.other("ReadyPayment"));

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — CANCEL 상태 → 멱등성 보장, DB 재처리 없음")
        void webhook_transactionCancelled_alreadyCancelled_skips()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID))
                    .thenReturn(TicketOrderStatus.CANCEL);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        // ── Transaction.Cancelled — 이미 FAIL로 확정된 주문(verifyCancelledAfterFailed) ──────

        @Test
        @DisplayName("Transaction.Cancelled — FAIL 주문인데 PortOne이 취소 완료를 보고 → DB 미변경, PAYMENT_WEBHOOK_REORDER_SLACK(FAIL·Transaction.Cancelled) 적재")
        void webhook_transactionCancelled_failOrder_portOneCancelled_publishesSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            stubPortOneCancelledPayment(AMOUNT);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentClientService).getPayment(PAYMENT_ID);
            org.mockito.ArgumentCaptor<PaymentWebhookReorderSlackEvent> captor =
                    org.mockito.ArgumentCaptor.forClass(PaymentWebhookReorderSlackEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), captor.capture());
            PaymentWebhookReorderSlackEvent event = captor.getValue();
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
            assertThat(event.orderStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(event.webhookType()).isEqualTo("Transaction.Cancelled");
            assertThat(event.pgTimestamp()).isEqualTo("2024-01-01T09:00");
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — FAIL 주문이고 PortOne도 취소 미보고(READY 등) → Slack 미적재, DB 미변경")
        void webhook_transactionCancelled_failOrder_portOneNotCancelled_noSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.other("FailedPayment"));

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentClientService).getPayment(PAYMENT_ID);
            verify(outboxEventPublisher, never()).publish(any(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
            verify(paymentTransactionService, never()).webhookConfirmCancelAndNotify(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — FAIL 주문이고 PortOne에 결제건 없음 → 예외 없이 스킵, Slack 미적재")
        void webhook_transactionCancelled_failOrder_portOneNoRecord_skips()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            when(paymentClientService.getPayment(PAYMENT_ID))
                    .thenThrow(new PaymentRecordNotFoundException(
                            "결제 조회 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException()));

            // when / then
            assertThatCode(() -> paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest()))
                    .doesNotThrowAnyException();
            verify(outboxEventPublisher, never()).publish(any(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Cancelled — CANCEL 주문은 PortOne 재조회 없이 스킵(FAIL만 재조회 대상)")
        void webhook_transactionCancelled_cancelOrder_doesNotQueryPortOne()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Cancelled", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.CANCEL);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verifyNoInteractions(paymentClientService);
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("알 수 없는 paymentId(Order.paymentKey로 역조회 실패) → 건너뜀, DB 미호출")
        void webhook_unknownPaymentId_skips() throws PaymentWebhookVerificationException {
            // given
            String unknownPaymentId = "order-does-not-exist";
            stubObjectMapper(buildWebhookDto("Transaction.Paid", unknownPaymentId));
            when(orderPort.findOrderIdByPaymentKey(unknownPaymentId)).thenReturn(Optional.empty());

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verifyNoInteractions(paymentTransactionService, paymentClientService);
        }

        // ── Transaction.Paid — FAIL/CANCEL 확정 후 뒤늦게 도착(웹훅 순서 역전) ──────

        @Test
        @DisplayName("Transaction.Paid — 이미 FAIL인데 PortOne이 실제 결제 완료를 보고 → DB 미변경, 알림 미발행 (수동 확인용 로그만)")
        void webhook_transactionPaid_alreadyFail_portOneReportsPaid_doesNotMutateState()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            stubPortOnePaidPayment(AMOUNT);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentClientService).getPayment(PAYMENT_ID);
            verify(paymentTransactionService, never())
                    .confirmSuccessAndNotify(anyLong(), any(), anyLong(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Paid — 이미 CANCEL인데 PortOne이 실제 결제 완료를 보고 → DB 미변경, 알림 미발행")
        void webhook_transactionPaid_alreadyCancel_portOneReportsPaid_doesNotMutateState()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.CANCEL);
            stubPortOnePaidPayment(AMOUNT);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentClientService).getPayment(PAYMENT_ID);
            verify(paymentTransactionService, never())
                    .confirmSuccessAndNotify(anyLong(), any(), anyLong(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Paid — 이미 FAIL이고 PortOne도 결제건 없음(정상 재시도) → 조용히 스킵")
        void webhook_transactionPaid_alreadyFail_portOneHasNoRecord_skipsQuietly()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            when(paymentClientService.getPayment(PAYMENT_ID))
                    .thenThrow(new PaymentRecordNotFoundException(
                            "결제 조회 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException()));

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService, never())
                    .confirmSuccessAndNotify(anyLong(), any(), anyLong(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        // ── 웹훅 순서 역전 감지 시 관리자 Slack 알림(PAYMENT_WEBHOOK_REORDER_SLACK outbox 적재) ──────

        @Test
        @DisplayName("Transaction.Paid — 이미 FAIL인데 PortOne이 결제 완료를 보고 → PAYMENT_WEBHOOK_REORDER_SLACK을 주문ID·FAIL·Transaction.Paid·감지 시각으로 적재")
        void webhook_transactionPaid_alreadyFail_portOneReportsPaid_publishesReorderSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            stubPortOnePaidPayment(AMOUNT);
            LocalDateTime before = LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul")).minusSeconds(1);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            org.mockito.ArgumentCaptor<PaymentWebhookReorderSlackEvent> captor =
                    org.mockito.ArgumentCaptor.forClass(PaymentWebhookReorderSlackEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), captor.capture());
            PaymentWebhookReorderSlackEvent event = captor.getValue();
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
            assertThat(event.orderStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(event.webhookType()).isEqualTo("Transaction.Paid");
            LocalDateTime after = LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul")).plusSeconds(1);
            assertThat(event.detectedAt()).isNotNull().isBetween(before, after);
        }

        @Test
        @DisplayName("Transaction.Paid — 이미 CANCEL인데 PortOne이 결제 완료를 보고 → PAYMENT_WEBHOOK_REORDER_SLACK을 CANCEL 상태로 적재")
        void webhook_transactionPaid_alreadyCancel_portOneReportsPaid_publishesReorderSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.CANCEL);
            stubPortOnePaidPayment(AMOUNT);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            org.mockito.ArgumentCaptor<PaymentWebhookReorderSlackEvent> captor =
                    org.mockito.ArgumentCaptor.forClass(PaymentWebhookReorderSlackEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), captor.capture());
            assertThat(captor.getValue().orderId()).isEqualTo(ORDER_ID);
            assertThat(captor.getValue().orderStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            assertThat(captor.getValue().webhookType()).isEqualTo("Transaction.Paid");
        }

        @Test
        @DisplayName("Transaction.Paid — 이미 FAIL이고 PortOne 상태가 결제 미완료(READY 등) → Slack 알림 미적재")
        void webhook_transactionPaid_alreadyFail_portOneNotPaid_doesNotPublishReorderSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.FAIL);
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.other("ReadyPayment"));

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentClientService).getPayment(PAYMENT_ID);
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("Transaction.Paid — 이미 CANCEL이고 PortOne에 결제건이 없음 → Slack 알림 미적재")
        void webhook_transactionPaid_alreadyCancel_portOneHasNoRecord_doesNotPublishReorderSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.CANCEL);
            when(paymentClientService.getPayment(PAYMENT_ID))
                    .thenThrow(new PaymentRecordNotFoundException(
                            "결제 조회 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException()));

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        // ── 순서 역전 Slack 알림의 PG사 발생 시각(pgTimestamp) ──────

        /** FAIL/CANCEL 확정 후 PortOne이 PAID를 보고하는 상황에서 웹훅 timestamp만 바꿔 발행된 이벤트를 꺼낸다. */
        private PaymentWebhookReorderSlackEvent publishReorderSlackWithTimestamp(
                TicketOrderStatus finalizedStatus, String timestamp) throws PaymentWebhookVerificationException {
            WebHookDto dto = buildWebhookDto("Transaction.Paid", PAYMENT_ID);
            ReflectionTestUtils.setField(dto, "timestamp", timestamp);
            stubObjectMapper(dto);
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(finalizedStatus);
            stubPortOnePaidPayment(AMOUNT);

            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            org.mockito.ArgumentCaptor<PaymentWebhookReorderSlackEvent> captor =
                    org.mockito.ArgumentCaptor.forClass(PaymentWebhookReorderSlackEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), captor.capture());
            return captor.getValue();
        }

        @Test
        @DisplayName("순서 역전 알림 — 웹훅 timestamp가 정상 ISO-8601(UTC)이면 Asia/Seoul 시각 문자열로 바꿔 pgTimestamp에 싣는다")
        void reorderSlack_validTimestamp_convertedToSeoul() throws PaymentWebhookVerificationException {
            PaymentWebhookReorderSlackEvent event =
                    publishReorderSlackWithTimestamp(TicketOrderStatus.FAIL, "2024-01-01T00:00:00Z");

            assertThat(event.pgTimestamp()).isEqualTo("2024-01-01T09:00");
            assertThat(event.orderStatus()).isEqualTo(TicketOrderStatus.FAIL);
        }

        @Test
        @DisplayName("순서 역전 알림 — CANCEL 확정 건도 초 단위가 있는 timestamp를 Asia/Seoul로 바꿔 싣는다(날짜 경계 넘김 포함)")
        void reorderSlack_validTimestampWithSeconds_cancel_convertedToSeoul() throws PaymentWebhookVerificationException {
            PaymentWebhookReorderSlackEvent event =
                    publishReorderSlackWithTimestamp(TicketOrderStatus.CANCEL, "2024-03-15T16:30:45Z");

            assertThat(event.pgTimestamp()).isEqualTo("2024-03-16T01:30:45");
            assertThat(event.orderStatus()).isEqualTo(TicketOrderStatus.CANCEL);
        }

        @Test
        @DisplayName("순서 역전 알림 — 웹훅 timestamp 형식이 잘못되면 예외 없이 원본 문자열을 그대로 싣고 알림은 적재한다")
        void reorderSlack_malformedTimestamp_keepsRawString() throws PaymentWebhookVerificationException {
            PaymentWebhookReorderSlackEvent event =
                    publishReorderSlackWithTimestamp(TicketOrderStatus.FAIL, "not-a-timestamp");

            assertThat(event.pgTimestamp()).isEqualTo("not-a-timestamp");
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
        }

        @Test
        @DisplayName("순서 역전 알림 — 웹훅 timestamp가 null이면 pgTimestamp는 null이고 알림은 적재한다")
        void reorderSlack_nullTimestamp_pgTimestampNull() throws PaymentWebhookVerificationException {
            PaymentWebhookReorderSlackEvent event =
                    publishReorderSlackWithTimestamp(TicketOrderStatus.FAIL, null);

            assertThat(event.pgTimestamp()).isNull();
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
        }

        @Test
        @DisplayName("순서 역전 알림 — 웹훅 timestamp가 빈 문자열이면 pgTimestamp는 null이고 알림은 적재한다")
        void reorderSlack_blankTimestamp_pgTimestampNull() throws PaymentWebhookVerificationException {
            PaymentWebhookReorderSlackEvent event =
                    publishReorderSlackWithTimestamp(TicketOrderStatus.CANCEL, "");

            assertThat(event.pgTimestamp()).isNull();
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
        }

        @Test
        @DisplayName("Transaction.Paid — PENDING 상태에서 정상 확정되면 순서 역전 Slack 알림은 적재하지 않는다")
        void webhook_transactionPaid_pendingConfirmed_doesNotPublishReorderSlack()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            stubPortOnePaidPayment(AMOUNT);
            when(orderPort.existsByOrderIdAndMemberWithdrawn(ORDER_ID, MemberStatus.DELETED)).thenReturn(false);
            Order mockOrder = buildMockOrderForNotification();
            when(paymentTransactionService.confirmSuccessAndNotify(
                    eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT), any()
            )).thenReturn(mockOrder);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), any());
        }

        @Test
        @DisplayName("Transaction.Paid — PENDING 상태, 회원이 이미 탈퇴(DELETED) → 관리자 취소 요청 없이 PENDING 유지(만료 처리에 위임), DB 변경·Slack 없음")
        void webhook_transactionPaid_pendingButMemberDeleted_leavesPendingWithoutAdminCancel()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            stubPortOnePaidPayment(AMOUNT);
            when(orderPort.existsByOrderIdAndMemberWithdrawn(ORDER_ID, MemberStatus.DELETED))
                    .thenReturn(true);

            // when / then
            assertThatCode(() -> paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest()))
                    .doesNotThrowAnyException();

            verify(paymentService, never()).cancelPaymentByAdmin(any(), any());
            verify(paymentClientService, never()).cancelPaymentByAdmin(any(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
            verify(paymentTransactionService, never())
                    .confirmSuccessAndNotify(anyLong(), any(), anyLong(), any());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("Transaction.Paid — PENDING 상태, 금액 불일치(TicketException) → 관리자 취소·FAIL 없이 PENDING 유지, PAYMENT_WEBHOOK_REORDER_SLACK(PENDING·Transaction.Paid) 적재")
        void webhook_transactionPaid_pendingPriceMismatch_publishesSlackOnly()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            stubPortOnePaidPayment(AMOUNT);
            when(orderPort.existsByOrderIdAndMemberWithdrawn(ORDER_ID, MemberStatus.DELETED))
                    .thenReturn(false);
            when(paymentTransactionService.confirmSuccessAndNotify(
                    eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT), any()))
                    .thenThrow(new TicketException("결제 금액이 일치하지 않습니다."));

            // when / then
            assertThatCode(() -> paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest()))
                    .doesNotThrowAnyException();

            org.mockito.ArgumentCaptor<PaymentWebhookReorderSlackEvent> captor =
                    org.mockito.ArgumentCaptor.forClass(PaymentWebhookReorderSlackEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK), captor.capture());
            PaymentWebhookReorderSlackEvent event = captor.getValue();
            assertThat(event.orderId()).isEqualTo(ORDER_ID);
            assertThat(event.orderStatus()).isEqualTo(TicketOrderStatus.PENDING);
            assertThat(event.webhookType()).isEqualTo("Transaction.Paid");
            assertThat(event.pgTimestamp()).isEqualTo("2024-01-01T09:00");
            verify(paymentService, never()).cancelPaymentByAdmin(any(), any());
            verify(paymentClientService, never()).cancelPaymentByAdmin(any(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Paid — PENDING 상태, 회원이 탈퇴하지 않음 → 정상적으로 confirmSuccess 확정, 관리자 취소 미호출")
        void webhook_transactionPaid_pendingAndMemberActive_confirmsSuccessNormally()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            stubPortOnePaidPayment(AMOUNT);
            when(orderPort.existsByOrderIdAndMemberWithdrawn(ORDER_ID, MemberStatus.DELETED))
                    .thenReturn(false);
            Order mockOrder = buildMockOrderForNotification();
            when(paymentTransactionService.confirmSuccessAndNotify(
                    eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT), any()
            )).thenReturn(mockOrder);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verify(paymentTransactionService)
                    .confirmSuccessAndNotify(eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT), any());
            verify(paymentService, never()).cancelPaymentByAdmin(any(), any());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("Transaction.Paid — 이미 SUCCESS → PortOne 재조회 없이 그대로 스킵 (멱등성)")
        void webhook_transactionPaid_alreadySuccess_skipsWithoutPortOneCall()
                throws PaymentWebhookVerificationException {
            // given
            stubObjectMapper(buildWebhookDto("Transaction.Paid", PAYMENT_ID));
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.SUCCESS);

            // when
            paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest());

            // then
            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never())
                    .confirmSuccessAndNotify(anyLong(), any(), anyLong(), any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  PortOne 서킷브레이커 게이트 — 진입점 맨 위에서 막는지
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("PortOneAvailabilityGuard — 서킷브레이커 게이트")
    class PortOneCircuitBreakerGateTests {

        @Test
        @DisplayName("handleWebhook — 서명 검증 통과 뒤 게이트가 막으면 파싱·타입 라우팅 전부 미도달")
        void handleWebhook_gateBlocks_throwsImmediately_skipsParsingAndRouting() {
            // given
            doThrow(new TicketException("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요."))
                    .when(portOneAvailabilityGuard).assertAvailable();

            // when / then
            assertThatThrownBy(() -> paymentWebhookService.handleWebhook("rawBody", buildMockWebhookRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("일시적으로 원활하지 않습니다");

            // objectMapper.readValue(파싱)까지도 못 갔는지 — 호출 자체가 없어야 한다
            verifyNoInteractions(objectMapper, paymentTransactionService, paymentClientService, orderPort);
        }
    }
}
