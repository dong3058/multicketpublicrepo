package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.PgPaymentFixtures;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.dto.AdminOrderRefundRequest;
import com.yeogong.demo.payment.dto.CancelAmountPreview;
import com.yeogong.demo.payment.dto.CancelAmountPreviewResponse;
import com.yeogong.demo.payment.dto.PaymentCancelRequest;
import com.yeogong.demo.payment.dto.PaymentCancelResponse;
import com.yeogong.demo.payment.dto.PaymentConfirmRequest;
import com.yeogong.demo.payment.dto.PaymentConfirmResponse;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.AlreadyProcessedOrderException;
import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.exception.PgProviderFailureException;
import com.yeogong.demo.redis.service.TicketOrderCacheService;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link PaymentService} 단위 테스트 — confirm/cancelPayment/adminCancelPayment(사용자·관리자
 * 확인·취소 경로)만 다룬다. 웹훅 처리({@code handleWebhook})는 {@link PaymentWebhookService}로
 * 분리됐으므로 그쪽 테스트({@code PaymentWebhookServiceTest})를 참고.
 *
 * <h3>분산락과 단위 테스트 환경</h3>
 * <p>{@code @DistributedLock} AOP는 단위 테스트에서 비활성화되므로 {@code confirm} / {@code cancelPayment}의
 * 락 로직은 검증 대상 외다.</p>
 *
 * <h3>paymentId ↔ orderId</h3>
 * <p>paymentId는 orderId로부터 역산할 수 없는 불투명 값(PaymentIdGenerator)이라, orderId만 아는 시점에는
 * {@code orderPort.findPaymentKeyByOrderId}로, paymentId만 들어온 시점에는
 * {@code orderPort.findOrderIdByPaymentKey}로 서로를 변환한다. {@link #setUp()}에서
 * {@code ORDER_ID ↔ PAYMENT_ID}를 양방향 기본 스텁으로 걸어둔다.</p>
 *
 * <h3>핵심 설계 원칙 검증</h3>
 * <ul>
 *   <li>PortOne 취소 API가 성공하면 같은 트랜잭션 안에서 바로 {@code confirmCancel}을 호출해 DB를
 *       CANCEL로 확정한다 — {@code confirm()}이 PortOne 확정 응답을 받은 자리에서 바로 DB를 SUCCESS로
 *       확정하는 것과 대칭이다. 이후 도착하는 Transaction.Cancelled 웹훅은 이미 CANCEL인 주문을 멱등하게
 *       건너뛰는 보정 경로일 뿐이다.</li>
 *   <li>취소는 전액 취소만 지원하며 SUCCESS 주문의 응답 상태는 항상 CANCEL이다.</li>
 *   <li>PENDING 주문은 {@code cancelPayment}로 취소할 수 없다(task.md 7번) — 한때
 *       {@code PendingOrderCancellationService}에 위임해 고객이 직접 포기할 수 있게 했으나 롤백됐다.
 *       지금은 FAIL/CANCEL과 동일하게 "결제 확인이 완료된 주문만 취소할 수 있습니다" 예외로 즉시
 *       차단된다 — PENDING 정리는 서버 주도 경로(Redis 지연 큐 + 안전망 배치)에만 맡긴다.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentServiceTest {

    @Mock private PaymentTransactionService paymentTransactionService;
    @Mock private TicketOrderCacheService    ticketOrderCacheService;
    @Mock private MemberService              memberService;
    @Mock private PaymentGateway       paymentClientService;
    @Mock private PaymentMethodResolutionService paymentMethodResolutionService;
    /** 기본(스텁 안 함)이면 void 메서드라 아무것도 안 던짐 — 서킷브레이커 CLOSED 상황과 동일하게 취급된다. */
    @Mock private PortOneAvailabilityGuard   portOneAvailabilityGuard;
    @Mock private OrderPort orderPort;
    /** JVM 메모리 락이라 목 없이 실제 객체를 주입한다. */
    @Spy  private OrderStatusLock            orderStatusLock = new OrderStatusLock();

    @InjectMocks
    private PaymentService paymentService;

    // ── 공통 픽스처 ──────────────────────────────────────────────────
    private static final Long   ORDER_ID       = 1L;
    private static final String PAYMENT_ID     = "order-test-payment-id";
    private static final Long   AMOUNT         = 50_000L;

    private Member mockMember;

    @BeforeEach
    void setUp() {
        mockMember = mock(Member.class);
        when(mockMember.getId()).thenReturn(99L);
        when(mockMember.getEmail()).thenReturn("test@test.com");
        when(memberService.securityMemberRead()).thenReturn(mockMember);
        // PG 재조회 기본값 — 취소 직전 재조회에서 "아직 취소되지 않은 결제"로 보이게 한다. 예전엔 SDK 결제건 목을
        // 스텁하지 않으면 null이 와서 instanceof 검사가 그냥 거짓이 됐는데, 포트는 null을 돌려주지 않으므로
        // 실제와 같은 결제 완료 상태를 기본으로 둔다. 개별 테스트의 스텁이 이 값을 덮어쓴다.
        lenient().when(paymentClientService.getPayment(any())).thenReturn(PgPaymentFixtures.paid(0L));

        // 구매 토큰 기본 스텁: 존재(소비 성공) — 개별 테스트에서 false로 오버라이드 가능
        when(ticketOrderCacheService.checkAndDeletePurchaseToken(PAYMENT_ID)).thenReturn(true);

        // orderId ↔ paymentId 양방향 기본 스텁 — orderId로 PortOne을 호출하는 경로(confirm/cancelPayment/
        // adminCancelPayment 등)에서 공유한다.
        when(orderPort.findPaymentKeyByOrderId(ORDER_ID)).thenReturn(Optional.of(PAYMENT_ID));
        when(orderPort.findOrderIdByPaymentKey(PAYMENT_ID)).thenReturn(Optional.of(ORDER_ID));

        // 취소 예상 금액 캐시 기본 스텁: SUCCESS 취소 흐름은 previewCancelAmount(GET)가 미리 캐싱해둔
        // 값을 소비한다는 전제이므로, 캐시가 있는(=정상적으로 GET을 먼저 호출한) 상태를 기본값으로 둔다.
        // 무료 주문 테스트 등 개별 테스트에서 필요시 오버라이드한다. LENIENT라 PENDING/FAIL 등
        // 이 캐시를 타지 않는 테스트에서도 안전하다.
        stubCancelPreview(AMOUNT, AMOUNT);
    }

    // ── 공통 헬퍼 ────────────────────────────────────────────────────

    /** PortOne confirmPayment 성공 스텁 */
    private void stubPortOneConfirm() {
        when(paymentClientService.confirmPayment(any(), any(), any())).thenReturn(Instant.now());
    }

    /** PortOne cancelPayment 성공 스텁 (소비자 취소·confirm 자동취소 공용 — 관리자 대행 환불은 별도 스텁) */
    private void stubPortOneCancel() {
        // 취소 API(cancelPayment/cancelPaymentByAdmin)는 void라 스텁하지 않은 기본 동작이 곧 성공이다.
    }

    /**
     * cancel 사전 검증 스텁 — 상태 가드는 {@code assertUserCancellable}(PaymentTransactionService) 안에 있어
     * SUCCESS가 아니면 그 메서드가 던지는 예외를, SUCCESS면 통과를 흉내 낸다. 가드 자체의 판정은
     * PaymentTransactionServiceCancelTest가 실제 메서드로 검증한다.
     */
    private void stubOrderStatus(TicketOrderStatus status) {
        if (status != TicketOrderStatus.SUCCESS) {
            when(paymentTransactionService.assertUserCancellable(eq(ORDER_ID), anyLong()))
                    .thenThrow(new TicketException("결제 확인이 완료된 주문만 취소할 수 있습니다. 현재 상태: " + status));
        }
    }

    /**
     * 취소 예상 금액 캐시(previewCancelAmount가 GET 조회 시점에 채워뒀다고 가정) 스텁 —
     * getAndDeleteCancelPreview(PAYMENT_ID)가 이 값을 반환하도록 설정한다. 캐시에 담긴 조회 회원은
     * mockMember(id=99L)로 고정 — cancelPayment의 회원 일치 검증(task.md 5번)을 통과하는 기본값이다.
     * 회원 불일치 시나리오는 stubCancelPreviewForMember로 별도 오버라이드한다.
     */
    private void stubCancelPreview(long expectedRefundAmount, long currentCancelableAmount) {
        stubCancelPreviewForMember(expectedRefundAmount, currentCancelableAmount, 99L);
    }

    /** stubCancelPreview와 동일하지만, 캐시에 담긴 조회 회원 id를 직접 지정한다 — 회원 불일치 테스트 전용. */
    private void stubCancelPreviewForMember(long expectedRefundAmount, long currentCancelableAmount, long memberId) {
        when(ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID))
                .thenReturn(Optional.of(new CancelAmountPreview(
                        expectedRefundAmount, currentCancelableAmount, memberId, "카드", null)));
    }

    /** 기본 결제 확인 요청 */
    private PaymentConfirmRequest buildConfirmRequest() {
        PaymentConfirmRequest req = new PaymentConfirmRequest();
        ReflectionTestUtils.setField(req, "paymentId",    PAYMENT_ID);
        ReflectionTestUtils.setField(req, "paymentToken", "token-xyz");
        ReflectionTestUtils.setField(req, "amount",       AMOUNT);
        return req;
    }

    /**
     * 취소 요청 — {@code PaymentCancelRequest}에는 애초에 amount/currentCancelableAmount 필드가
     * 없으므로(소비자 직접 취소는 항상 캐시된 값을 쓴다) 전체 취소용/무료 주문용 요청을 굳이 나눌
     * 필요가 없다 — 실제 환불액은 {@link #stubCancelPreview}로 캐시를 어떻게 스텁하느냐로만 결정된다.
     */
    private PaymentCancelRequest buildCancelRequest() {
        return PaymentCancelRequest.builder()
                .paymentId(PAYMENT_ID)
                .reason("고객 요청")
                .build();
    }

    /**
     * adminCancelPayment 전용 — orderPort.findByIdWithMember가 반환할 실제 Order 엔티티(member.id=5L 고정).
     * mock(Order.class)/mock(Member.class) 대신 reflection으로 필드를 채운 실제 인스턴스를 쓴다 — Order는
     * final이 아닌 평범한 JPA 엔티티라 목으로 만들 수는 있지만, getPaymentKey()/getMember() 같은 단순
     * getter 여러 개를 연속으로 스텁하는 대신 다른 테스트들의 buildOrder류 헬퍼(OrderTest 등)와 동일하게
     * 실제 인스턴스로 구성하는 편이 더 단순하고 이후 유지보수에도 안전하다.
     */
    private Order buildMockOrderForAdminCancel(TicketOrderStatus status) {
        Member owner = Member.builder().email("owner@test.com").nickName("주문자").build();
        ReflectionTestUtils.setField(owner, "id", 5L);

        Order order = new Order();
        ReflectionTestUtils.setField(order, "paymentKey", PAYMENT_ID);
        ReflectionTestUtils.setField(order, "ticketOrderStatus", status);
        ReflectionTestUtils.setField(order, "member", owner);
        ReflectionTestUtils.setField(order, "paidAmount", AMOUNT);
        ReflectionTestUtils.setField(order, "paymentMethod", "카드");
        return order;
    }

    /** 관리자 환불 요청 */
    private AdminOrderRefundRequest buildAdminRefundRequest(long amount) {
        AdminOrderRefundRequest request = new AdminOrderRefundRequest();
        ReflectionTestUtils.setField(request, "amount", amount);
        ReflectionTestUtils.setField(request, "reason", "관리자 대행 환불");
        return request;
    }

    // ════════════════════════════════════════════════════════════════════
    //  confirm 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("confirm — 결제 확인")
    class ConfirmTests {

        @Test
        @DisplayName("성공 → SUCCESS 반환, confirmFail 미호출")
        void confirm_success() {
            // given
            stubPortOneConfirm();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(ORDER_ID);
            when(mockOrder.getPaymentKey()).thenReturn(PAYMENT_ID);
            when(mockOrder.getPaidAmount()).thenReturn(AMOUNT);
            when(mockOrder.resolveDiscountAmount()).thenReturn(5_000L);
            when(paymentTransactionService.confirmSuccessAndMail(
                    eq(ORDER_ID), eq(99L), any(LocalDateTime.class), eq(AMOUNT), any()
            )).thenReturn(mockOrder);

            // when
            PaymentConfirmResponse response = paymentService.confirm(buildConfirmRequest());

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertThat(response.getPaymentId()).isEqualTo(PAYMENT_ID);
            assertThat(response.getOrderId()).isEqualTo(ORDER_ID);
            assertThat(response.getPaidAmount()).isEqualTo(AMOUNT);
            assertThat(response.getDiscountAmount()).isEqualTo(5_000L);
            verify(paymentTransactionService, never()).confirmFail(anyLong());
        }

        @Test
        @DisplayName("구매 토큰 없음(만료 또는 중복) → 즉시 TicketException, PortOne·DB 미호출")
        void confirm_tokenMissing_throwsImmediately() {
            // given: Redis 토큰 소비 실패 (만료 또는 이미 소비된 상태)
            when(ticketOrderCacheService.checkAndDeletePurchaseToken(PAYMENT_ID)).thenReturn(false);

            // when / then
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 처리된 주문이거나 결제 세션이 만료되었습니다");

            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never()).getOrderStatus(anyLong());
            verify(paymentTransactionService, never()).confirmFail(anyLong());
            verify(paymentTransactionService, never())
                    .confirmSuccessAndMail(anyLong(), anyLong(), any(), anyLong(), any());
        }

        @Test
        @DisplayName("토큰 소비 후 DB 상태가 PENDING 아님(웹훅 선처리 경쟁) → TicketException, PortOne 미호출")
        void confirm_tokenConsumedButDbNotPending_throwsImmediately() {
            // given: checkAndDelete 기본 스텁(true) 유지, 웹훅이 먼저 SUCCESS로 바꾼 경우
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.SUCCESS);

            // when / then
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 처리된 주문입니다");

            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never()).confirmFail(anyLong());
            verify(paymentTransactionService, never())
                    .confirmSuccessAndMail(anyLong(), anyLong(), any(), anyLong(), any());
        }

        @Test
        @DisplayName("confirmSuccess에서 AlreadyProcessedOrderException → 그대로 전파, confirmFail 미호출")
        void confirm_dbNotPending_propagatesAlreadyProcessedOrderException() {
            // given: PENDING 상태지만 confirmSuccess 내부에서 동시 처리로 인한 AlreadyProcessedOrderException
            stubPortOneConfirm();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentTransactionService.confirmSuccessAndMail(any(), any(), any(), any(), any()))
                    .thenThrow(new AlreadyProcessedOrderException("이미 처리된 주문입니다: " + ORDER_ID));

            // when / then: AlreadyProcessedOrderException ≠ TicketException → 그대로 전파
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isInstanceOf(AlreadyProcessedOrderException.class)
                    .hasMessageContaining("이미 처리된 주문입니다");

            verify(paymentTransactionService, never()).confirmFail(anyLong());
        }

        @Test
        @DisplayName("금액 불일치(TicketException) → PortOne 관리자 취소 직후 confirmFailAndNotify로 직접 FAIL 확정, FAIL 반환")
        void confirm_priceMismatch_returnsFail_confirmsFailDirectly() {
            // given
            stubPortOneConfirm();
            stubPortOneCancel();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentTransactionService.confirmSuccessAndMail(any(), any(), any(), any(), any()))
                    .thenThrow(new TicketException("결제 금액이 일치하지 않습니다."));

            // when
            PaymentConfirmResponse response = paymentService.confirm(buildConfirmRequest());

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(response.getOrderId()).isEqualTo(ORDER_ID);
            assertThat(response.getPaidAmount()).isEqualTo(0L);
            assertThat(response.getDiscountAmount()).isEqualTo(0L);
            // 관리자 자동 취소는 웹훅을 보내지 않으므로 취소 뒤 여기서 직접 FAIL을 확정한다
            org.mockito.InOrder inOrder = inOrder(paymentClientService, paymentTransactionService);
            inOrder.verify(paymentClientService, times(1)).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
            inOrder.verify(paymentTransactionService, times(1)).confirmFailAndNotify(ORDER_ID);
        }

        @Test
        @DisplayName("금액 불일치 → PortOne 취소 후 confirmFailAndNotify가 AlreadyProcessedOrderException(다른 경로가 먼저 확정) → 무시하고 FAIL 응답")
        void confirm_priceMismatch_confirmFailAlreadyProcessed_stillReturnsFail() {
            // given
            stubPortOneConfirm();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentTransactionService.confirmSuccessAndMail(any(), any(), any(), any(), any()))
                    .thenThrow(new TicketException("결제 금액이 일치하지 않습니다."));
            when(paymentTransactionService.confirmFailAndNotify(ORDER_ID))
                    .thenThrow(new AlreadyProcessedOrderException("이미 처리된 주문입니다: " + ORDER_ID));

            // when
            PaymentConfirmResponse response = paymentService.confirm(buildConfirmRequest());

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(response.getOrderId()).isEqualTo(ORDER_ID);
            assertThat(response.getPaidAmount()).isEqualTo(0L);
            verify(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
            verify(paymentTransactionService).confirmFailAndNotify(ORDER_ID);
        }

        @Test
        @DisplayName("금액 불일치 → PortOne이 이미 취소됨(PaymentAlreadyCancelledException) → 흡수하고 직접 FAIL 확정, FAIL 응답")
        void confirm_priceMismatch_alreadyCancelledOnPortOne_confirmsFailDirectly() {
            // given
            stubPortOneConfirm();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentTransactionService.confirmSuccessAndMail(any(), any(), any(), any(), any()))
                    .thenThrow(new TicketException("결제 금액이 일치하지 않습니다."));
            doThrow(new PaymentAlreadyCancelledException("이미 취소된 결제건입니다.", new RuntimeException()))
                    .when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());

            // when
            PaymentConfirmResponse response = paymentService.confirm(buildConfirmRequest());

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.FAIL);
            verify(paymentTransactionService).confirmFailAndNotify(ORDER_ID);
        }

        @Test
        @DisplayName("PortOne에 결제건이 존재하지 않음(PaymentRecordNotFoundException) → TicketException으로 변환")
        void confirm_paymentRecordNotFound_throwsTicketException() {
            // given
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentClientService.confirmPayment(any(), any(), any()))
                    .thenThrow(new PaymentRecordNotFoundException(
                            "결제 확정 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException()));

            // when / then
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제건을 찾을 수 없습니다");

            verify(paymentTransactionService, never())
                    .confirmSuccessAndMail(anyLong(), any(), any(), anyLong(), any());
        }

        @Test
        @DisplayName("금액 불일치 후 PortOne 취소 요청이 아직 승인 전(PaymentNotPaidException) → TicketException 전파, 주문은 PENDING으로 남아 배치 정리에 위임")
        void confirm_priceMismatch_cancelNotPaidYet_throwsTicketException_leavesOrderPending() {
            // given
            stubPortOneConfirm();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentTransactionService.confirmSuccessAndMail(any(), any(), any(), any(), any()))
                    .thenThrow(new TicketException("결제 금액이 일치하지 않습니다."));
            doThrow(new PaymentNotPaidException("아직 승인되지 않은 결제입니다.", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());

            // when / then
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isInstanceOf(TicketException.class);

            // 이번 트랜잭션에서 FAIL을 확정 짓지 않음 — 주문은 PENDING으로 남아 15분 뒤 배치가 정리한다.
            verify(paymentTransactionService, never()).confirmFail(anyLong());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }

        @Test
        @DisplayName("금액 불일치 후 PortOne 자동 취소가 PG사 오류(PgProviderFailureException) → 'PG사 오류' TicketException으로 변환, FAIL 응답·confirmFail 없음")
        void confirm_priceMismatch_cancelPgProviderFailure_throwsTicketException() {
            // given
            stubPortOneConfirm();
            when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
            when(paymentTransactionService.confirmSuccessAndMail(any(), any(), any(), any(), any()))
                    .thenThrow(new TicketException("결제 금액이 일치하지 않습니다."));
            doThrow(new PgProviderFailureException("PG사 오류", new RuntimeException()))
                    .when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());

            // when / then — 원본 PgProviderFailureException이 새나가지 않고 TicketException으로 바뀐다
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isExactlyInstanceOf(TicketException.class)
                    .hasMessageContaining("PG사 오류");

            verify(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
            verify(paymentTransactionService, never()).confirmFail(anyLong());
            verify(paymentTransactionService, never()).confirmFailAndNotify(anyLong());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  cancelPayment 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("cancelPayment — 결제 취소")
    class CancelPaymentTests {

        @Test
        @DisplayName("이미 CANCEL 상태 → §1 SUCCESS 가드에서 즉시 TicketException, PortOne·DB 취소 미호출")
        void cancelPayment_alreadyCancelled_throwsImmediately() {
            // given
            stubOrderStatus(TicketOrderStatus.CANCEL);

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 취소할 수 있습니다");

            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never())
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            // 현재 시그니처: confirmCancel(Long orderId, LocalDateTime cancelledAt, long refundAmount) — PortOne에 요청한 실제 환불액을 그대로 저장
            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("§4 PortOne 재조회에서 이미 CancelledPayment로 확인됨 → 즉시 차단, cancelPayment API 미호출")
        void cancelPayment_portOneReportsAlreadyCancelled_blocksBeforeCancelRequest() {
            // given: DB는 SUCCESS(§1 통과)이지만 PortOne 재조회(§4)에서 이미 취소된 것으로 확인되는 상황
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.cancelled());

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 취소된 주문");

            verify(paymentClientService, never()).cancelPayment(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("§4 PortOne 재조회에서 PartialCancelledPayment로 확인됨(CancelledPayment와 형제 타입) → 즉시 차단, cancelPayment API 미호출")
        void cancelPayment_portOneReportsPartiallyCancelled_blocksBeforeCancelRequest() {
            // given
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.partialCancelled());

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 취소된 주문");

            verify(paymentClientService, never()).cancelPayment(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("§4 PortOne 재조회에서 결제건이 존재하지 않음 → TicketException으로 변환, cancelPayment API 미호출")
        void cancelPayment_preRequestLookupFindsNoRecord_throwsTicketException() {
            // given
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            when(paymentClientService.getPayment(PAYMENT_ID))
                    .thenThrow(new PaymentRecordNotFoundException(
                            "결제 조회 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException()));

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제건을 찾을 수 없습니다");

            verify(paymentClientService, never()).cancelPayment(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("PENDING 상태 → 즉시 TicketException(task.md 7번, 고객 직접 취소 롤백), 캐시·PortOne 미호출")
        void cancelPayment_pendingStatus_throwsImmediately() {
            // given: 한때 PendingOrderCancellationService에 위임해 허용했으나 롤백됨 — 지금은 FAIL/CANCEL과
            // 동일하게 SUCCESS가 아닌 상태로 취급되어 §1 가드에서 즉시 차단된다.
            stubOrderStatus(TicketOrderStatus.PENDING);

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 취소할 수 있습니다");

            verifyNoInteractions(paymentClientService);
            verify(ticketOrderCacheService, never()).getAndDeleteCancelPreview(anyString());
            verify(paymentTransactionService, never())
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("FAIL 상태 → 즉시 TicketException, validateForCancel·PortOne 미호출")
        void cancelPayment_failStatus_throwsImmediately() {
            // given
            stubOrderStatus(TicketOrderStatus.FAIL);

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 취소할 수 있습니다");

            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never())
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("전체 취소 → CANCEL 반환, PortOne 취소 성공 직후 confirmCancel 트랜잭션으로 즉시 DB 확정")
        void cancelPayment_fullCancel_returnsCancelStatus() {
            // given
            stubPortOneCancel();
            stubOrderStatus(TicketOrderStatus.SUCCESS);

            // when
            PaymentCancelResponse response =
                    paymentService.cancelPayment(buildCancelRequest());

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            // PortOne 취소 API가 성공했으므로 confirm()과 대칭으로 confirmCancel 트랜잭션에서 즉시 DB CANCEL 확정 —
            // 이후 도착하는 Transaction.Cancelled 웹훅은 이미 CANCEL인 주문을 멱등하게 건너뛰는 보정 경로일 뿐이다.
            verify(paymentTransactionService).confirmCancel(eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT));
            // 완료 화면 보강 필드(task.md) — GET 조회 시점에 캐싱해둔 preview 값을 재계산 없이 그대로 반영한다.
            assertThat(response.getRefundAmount()).isEqualTo(AMOUNT);
            assertThat(response.getCancelFeeAmount()).isEqualTo(0L);
            assertThat(response.getRefundMethod()).isEqualTo("카드");
            assertThat(response.getExpectedRefundPeriod()).isNotBlank();
            assertThat(response.getCancelledAt()).isNotNull();
        }

        @Test
        @DisplayName("전체 취소 → PaymentClientService.cancelPayment에 취소 예상 금액 캐시값·인증된 회원 이메일·paymentId 위임")
        void cancelPayment_fullCancel_delegatesToPaymentClientService() {
            // given
            stubPortOneCancel();
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            PaymentCancelRequest request = buildCancelRequest();

            // when
            paymentService.cancelPayment(request);

            // then: PaymentCancelRequest에는 애초에 amount/currentCancelableAmount 필드가 없다 —
            // 그 값은 별도 인자로 전달되며, 요청 본문이 아니라 캐시된(setUp의 stubCancelPreview(AMOUNT, AMOUNT))
            // 값이 그대로 쓰인다.
            // mockMember.getEmail()을 verify() 인자 목록 안에서 직접 호출하면 매처 기록 도중 또 다른
            // 목 호출이 끼어들어 Mockito가 매처 스택을 잘못 해석한다 — 미리 변수로 뽑아 raw 값으로 넘긴다.
            String memberEmail = mockMember.getEmail();
            verify(paymentClientService).cancelPayment(
                    eq(request), eq(AMOUNT), eq(AMOUNT), eq(memberEmail), eq(PAYMENT_ID));
        }

        @Test
        @DisplayName("PortOne에 결제건이 존재하지 않음(PaymentRecordNotFoundException) → TicketException으로 변환")
        void cancelPayment_paymentRecordNotFound_throwsTicketException() {
            // given
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            doThrow(new PaymentRecordNotFoundException(
                            "결제 취소 실패 - 결제건을 찾을 수 없습니다. paymentId=" + PAYMENT_ID, new RuntimeException())).when(paymentClientService).cancelPayment(any(), any(), any(), any(), any());

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제건을 찾을 수 없습니다");
        }

        @Test
        @DisplayName("PortOne 취소 API가 PG사 오류(PgProviderFailureException) → 'PG사 오류' TicketException으로 변환, confirmCancel 미호출")
        void cancelPayment_pgProviderFailure_throwsTicketException() {
            // given
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            doThrow(new PgProviderFailureException("PG사 오류", new RuntimeException()))
                    .when(paymentClientService).cancelPayment(any(), any(), any(), any(), any());

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isExactlyInstanceOf(TicketException.class)
                    .hasMessageContaining("PG사 오류");

            // PortOne 취소가 성공하지 않았으므로 DB CANCEL 확정으로 넘어가지 않는다
            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("무료 주문(amount=0) → PortOne 미호출, confirmCancel로 즉시 DB 확정")
        void cancelPayment_freeOrder_skipsPortOne_usesConfirmCancel() {
            // given: 캐시된 예상 환불액이 0원(정책상 100% 취소 수수료 구간 등) — 요청 본문의 amount는
            // 참고되지 않으므로 buildCancelRequest()의 amount:0 여부와 무관하게 캐시가 기준이다.
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            stubCancelPreview(0L, AMOUNT);

            // when
            PaymentCancelResponse response =
                    paymentService.cancelPayment(buildCancelRequest());

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService).confirmCancel(eq(ORDER_ID), any(LocalDateTime.class), eq(0L));
            // 0원 환불이므로 캐시된 잔액(AMOUNT) 전액이 취소 수수료로 잡힌다.
            assertThat(response.getRefundAmount()).isEqualTo(0L);
            assertThat(response.getCancelFeeAmount()).isEqualTo(AMOUNT);
        }

        @Test
        @DisplayName("취소 예상 금액 캐시 없음(미조회 또는 TTL 만료) → 즉시 TicketException, PortOne 미호출")
        void cancelPayment_noCachedPreview_throwsImmediately() {
            // given: GET /ticket/{paymentId}/cancel-amount를 먼저 호출하지 않았거나 캐시가 만료된 상황
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            when(ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID)).thenReturn(Optional.empty());

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("취소 예상 금액 조회가 필요합니다");

            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("캐시된 조회 회원과 취소 요청 회원이 다름 → 즉시 TicketException, PortOne 미호출(task.md 5번)")
        void cancelPayment_cachedPreviewMemberMismatch_throwsImmediately() {
            // given: GET 조회는 다른 회원(id=1234L)이 했지만, 지금 취소 요청은 mockMember(id=99L)가 보낸 상황
            stubOrderStatus(TicketOrderStatus.SUCCESS);
            stubCancelPreviewForMember(AMOUNT, AMOUNT, 1234L);

            // when / then
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("취소 예상 금액을 조회한 회원과 취소를 요청한 회원이 일치하지 않습니다");

            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  previewCancelAmount 테스트 — 취소 예상 금액 GET 조회 + Redis 캐싱
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("previewCancelAmount — 취소 예상 금액 조회")
    class PreviewCancelAmountTests {

        @Test
        @DisplayName("조회 성공 → 응답 반환, Redis에 캐싱")
        void previewCancelAmount_success_cachesAndReturns() {
            // given
            LocalDateTime enableDate = LocalDateTime.now().plusDays(10);
            CancelAmountPreview preview = new CancelAmountPreview(45_000L, 50_000L, 99L, "카드", enableDate);
            when(paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, 99L))
                    .thenReturn(preview);

            // when
            CancelAmountPreviewResponse response = paymentService.previewCancelAmount(PAYMENT_ID);

            // then
            assertThat(response.getPaymentId()).isEqualTo(PAYMENT_ID);
            assertThat(response.getExpectedRefundAmount()).isEqualTo(45_000L);
            assertThat(response.getCurrentCancelableAmount()).isEqualTo(50_000L);
            // 조회 화면 보강 필드(task.md, "취소 예상 금액 조회 응답에 누락된 값" 항목)
            assertThat(response.getCancelFeeAmount()).isEqualTo(5_000L);
            assertThat(response.getRefundMethod()).isEqualTo("카드");
            assertThat(response.getExpectedRefundPeriod()).isNotBlank();
            assertThat(response.getCancelableUntil()).isEqualTo(enableDate);
            // cancelValidUntil = 조회 시점 + TTL(10분) — cancelableUntil(공연 시작 시각)과는 별개.
            // LocalDateTime.now() 호출 시점 차이가 있을 수 있어 근사치로 검증한다.
            assertThat(response.getCancelValidUntil())
                    .isCloseTo(LocalDateTime.now().plusMinutes(TicketOrderCacheService.CANCEL_PREVIEW_TTL_MINUTES),
                            within(5, ChronoUnit.SECONDS));
            verify(ticketOrderCacheService).setCancelPreview(PAYMENT_ID, preview);
        }

        @Test
        @DisplayName("존재하지 않는 paymentId → TicketException, 금액 계산·캐싱 미호출")
        void previewCancelAmount_paymentNotFound_throwsImmediately() {
            // given
            when(orderPort.findOrderIdByPaymentKey(PAYMENT_ID)).thenReturn(Optional.empty());

            // when / then
            assertThatThrownBy(() -> paymentService.previewCancelAmount(PAYMENT_ID))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제건을 찾을 수 없습니다");

            verifyNoInteractions(ticketOrderCacheService);
            verify(paymentTransactionService, never())
                    .calculateExpectedCancelAmount(anyLong(), anyLong());
        }

        @Test
        @DisplayName("본인 소유가 아니거나 SUCCESS가 아닌 주문 → calculateExpectedCancelAmount의 예외를 그대로 전파, 캐싱 미호출")
        void previewCancelAmount_notCancellable_propagatesException_skipsCaching() {
            // given
            when(paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, 99L))
                    .thenThrow(new TicketException("결제 확인이 완료된 주문만 취소할 수 있습니다. 현재 상태: PENDING"));

            // when / then
            assertThatThrownBy(() -> paymentService.previewCancelAmount(PAYMENT_ID))
                    .isInstanceOf(TicketException.class);

            verifyNoInteractions(ticketOrderCacheService);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  adminCancelPayment 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("adminCancelPayment — 관리자 환불(SUCCESS→CANCEL)")
    class AdminCancelPaymentTests {

        @Test
        @DisplayName("존재하지 않는 주문 → TicketException, validateForCancel·PortOne 미호출")
        void adminCancelPayment_orderNotFound_throwsImmediately() {
            // given
            when(orderPort.findByIdWithMember(ORDER_ID)).thenReturn(Optional.empty());

            // when / then
            assertThatThrownBy(() -> paymentService.adminCancelPayment(ORDER_ID, buildAdminRefundRequest(AMOUNT)))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("주문을 찾을 수 없습니다");

            verify(paymentTransactionService, never())
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            verifyNoInteractions(paymentClientService);
        }

        @Test
        @DisplayName("SUCCESS가 아닌 주문(CANCEL) → §1 가드에서 즉시 TicketException, validateForCancel·PortOne 미호출")
        void adminCancelPayment_nonSuccessOrder_throwsImmediately() {
            // given
            when(orderPort.findByIdWithMember(ORDER_ID))
                    .thenReturn(Optional.of(buildMockOrderForAdminCancel(TicketOrderStatus.CANCEL)));

            // when / then
            assertThatThrownBy(() -> paymentService.adminCancelPayment(ORDER_ID, buildAdminRefundRequest(AMOUNT)))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 환불할 수 있습니다");

            verify(paymentTransactionService, never())
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            verifyNoInteractions(paymentClientService);
        }

        @Test
        @DisplayName("소유권 검증은 authenticatedMember(관리자)가 아니라 주문 소유 회원 id로 수행한다")
        void adminCancelPayment_validatesWithOrderOwnerId_notAdminId() {
            // given: 주문 소유 회원 id=5, 관리자(mockMember) id=99 — 서로 다름
            when(orderPort.findByIdWithMember(ORDER_ID))
                    .thenReturn(Optional.of(buildMockOrderForAdminCancel(TicketOrderStatus.SUCCESS)));
            doNothing().when(paymentTransactionService)
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.paid(0L));

            // when
            paymentService.adminCancelPayment(ORDER_ID, buildAdminRefundRequest(AMOUNT));

            // then
            verify(paymentTransactionService).validateForCancel(ORDER_ID, 5L, AMOUNT);
        }

        @Test
        @DisplayName("PortOne 재조회에서 이미 CancelledPayment로 확인됨 → 즉시 차단, 관리자 취소 API 미호출")
        void adminCancelPayment_portOneReportsAlreadyCancelled_blocksBeforeCancelRequest() {
            // given
            when(orderPort.findByIdWithMember(ORDER_ID))
                    .thenReturn(Optional.of(buildMockOrderForAdminCancel(TicketOrderStatus.SUCCESS)));
            doNothing().when(paymentTransactionService)
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.cancelled());

            // when / then
            assertThatThrownBy(() -> paymentService.adminCancelPayment(ORDER_ID, buildAdminRefundRequest(AMOUNT)))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 취소된 주문");

            verify(paymentClientService, never()).cancelPaymentAsAdmin(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("환불 요청 성공 → CANCEL 반환, PaymentClientService.cancelPaymentAsAdmin에 관리자 이메일·paymentId 위임, confirmCancel로 즉시 DB 확정")
        void adminCancelPayment_success_delegatesToCancelPaymentAsAdmin() {
            // given
            when(orderPort.findByIdWithMember(ORDER_ID))
                    .thenReturn(Optional.of(buildMockOrderForAdminCancel(TicketOrderStatus.SUCCESS)));
            doNothing().when(paymentTransactionService)
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.paid(0L));
            AdminOrderRefundRequest request = buildAdminRefundRequest(AMOUNT);

            // when
            PaymentCancelResponse response = paymentService.adminCancelPayment(ORDER_ID, request);

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            // mockMember.getEmail()을 verify() 인자 목록 안에서 직접 호출하면 매처 기록 도중 또 다른
            // 목 호출이 끼어들어 Mockito가 매처 스택을 잘못 해석한다 — 미리 변수로 뽑아 raw 값으로 넘긴다.
            String adminEmail = mockMember.getEmail();
            verify(paymentClientService).cancelPaymentAsAdmin(any(PaymentCancelRequest.class),
                    eq(AMOUNT), any(), eq(adminEmail), eq(PAYMENT_ID));
            // cancelPayment와 동일하게, PortOne 취소 성공 직후 confirmCancel 트랜잭션으로 즉시 DB CANCEL 확정한다.
            verify(paymentTransactionService).confirmCancel(eq(ORDER_ID), any(LocalDateTime.class), eq(AMOUNT));
            // 완료 화면 보강 필드 — adminCancelPayment는 preview 캐시를 거치지 않으므로(task.md 4번)
            // order에서 직접 읽는다(buildMockOrderForAdminCancel이 paidAmount=AMOUNT, paymentMethod="카드"로 구성).
            assertThat(response.getRefundAmount()).isEqualTo(AMOUNT);
            assertThat(response.getCancelFeeAmount()).isEqualTo(0L);
            assertThat(response.getRefundMethod()).isEqualTo("카드");
            assertThat(response.getCancelledAt()).isNotNull();
        }

        @Test
        @DisplayName("PortOne 관리자 취소 API가 PG사 오류(PgProviderFailureException) → 'PG사 오류' TicketException으로 변환, confirmCancel 미호출")
        void adminCancelPayment_pgProviderFailure_throwsTicketException() {
            // given
            when(orderPort.findByIdWithMember(ORDER_ID))
                    .thenReturn(Optional.of(buildMockOrderForAdminCancel(TicketOrderStatus.SUCCESS)));
            doNothing().when(paymentTransactionService)
                    .validateForCancel(anyLong(), anyLong(), anyLong());
            when(paymentClientService.getPayment(PAYMENT_ID)).thenReturn(PgPaymentFixtures.paid(0L));
            doThrow(new PgProviderFailureException("PG사 오류", new RuntimeException()))
                    .when(paymentClientService).cancelPaymentAsAdmin(any(), any(), any(), any(), any());

            // when / then
            assertThatThrownBy(() -> paymentService.adminCancelPayment(ORDER_ID, buildAdminRefundRequest(AMOUNT)))
                    .isExactlyInstanceOf(TicketException.class)
                    .hasMessageContaining("PG사 오류");

            verify(paymentTransactionService, never()).confirmCancel(anyLong(), any(), anyLong());
        }

        @Test
        @DisplayName("환불 금액 0원 → PortOne 미호출, confirmCancel로 즉시 DB 확정")
        void adminCancelPayment_zeroAmount_skipsPortOne_usesConfirmCancel() {
            // given
            when(orderPort.findByIdWithMember(ORDER_ID))
                    .thenReturn(Optional.of(buildMockOrderForAdminCancel(TicketOrderStatus.SUCCESS)));
            doNothing().when(paymentTransactionService)
                    .validateForCancel(anyLong(), anyLong(), anyLong());

            // when
            PaymentCancelResponse response =
                    paymentService.adminCancelPayment(ORDER_ID, buildAdminRefundRequest(0L));

            // then
            assertThat(response.getStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService).confirmCancel(eq(ORDER_ID), any(LocalDateTime.class), eq(0L));
            // 관리자가 0원 환불을 결정했으므로, order의 취소 전 잔액(AMOUNT) 전액이 취소 수수료로 잡힌다.
            assertThat(response.getRefundAmount()).isEqualTo(0L);
            assertThat(response.getCancelFeeAmount()).isEqualTo(AMOUNT);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  PortOne 서킷브레이커 게이트 — 각 진입점 맨 위에서 막는지
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("PortOneAvailabilityGuard — 서킷브레이커 게이트")
    class PortOneCircuitBreakerGateTests {

        @Test
        @DisplayName("confirm — 게이트가 막으면 즉시 전파, 토큰·DB·PortOne 전부 미호출")
        void confirm_gateBlocks_throwsImmediately_skipsEverythingElse() {
            // given
            doThrow(new TicketException("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요."))
                    .when(portOneAvailabilityGuard).assertAvailable();

            // when / then
            assertThatThrownBy(() -> paymentService.confirm(buildConfirmRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("일시적으로 원활하지 않습니다");

            verifyNoInteractions(ticketOrderCacheService, paymentClientService, paymentTransactionService, orderPort);
        }

        @Test
        @DisplayName("cancelPayment — 게이트가 막으면 즉시 전파, 무료 주문 분기도 도달 못 함")
        void cancelPayment_gateBlocks_throwsImmediately_skipsEverythingElse() {
            // given
            doThrow(new TicketException("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요."))
                    .when(portOneAvailabilityGuard).assertAvailable();

            // when / then — 무료 주문(amount=0)이라도 가격을 확인하기 전에 막힌다
            assertThatThrownBy(() -> paymentService.cancelPayment(buildCancelRequest()))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("일시적으로 원활하지 않습니다");

            verifyNoInteractions(paymentClientService, paymentTransactionService, orderPort);
        }
    }
}
