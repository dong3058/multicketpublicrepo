package com.yeogong.demo.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.payment.port.OrderStockPort.ReleaseOutcome;
import org.springframework.transaction.PlatformTransactionManager;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderEvent;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.InvalidOrderStatusTransitionException;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.exception.TicketException;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PaymentTransactionService#validateForCancel} — 취소 요청 금액이 일수 기반
 * 환불 정책({@link Order#calculateRefundAmount})으로 계산한 예상 환불액과 일치하는지 검증한다.
 *
 * <p>취소 확정 전(cancelAt=null) 단계에서 검증하므로, 계산 기준 시각은 {@code LocalDateTime.now()}다.
 * 여기서는 관람일을 {@code now}로부터 10일 이상 뒤로 잡아 항상 100% 환불 구간에 들어오게 하여
 * "지금(now) 기준"이라는 전제 자체를 흔들지 않고 일치/불일치 시나리오만 검증한다.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentTransactionServiceCancelTest {

    @Mock private OrderPort orderPort;
    @Mock private OrderStockPort orderStockPort;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private TicketPurchaseLogPort ticketPurchaseLogPort;
    @Mock private OrderStatusTransitionService orderStatusTransitionService;

    @InjectMocks
    private PaymentTransactionService paymentTransactionService;

    private static final Long ORDER_ID = 1L;
    private static final Long MEMBER_ID = 99L;

    private Order order;

    @BeforeEach
    void setUp() {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(MEMBER_ID);

        order = new Order();
        ReflectionTestUtils.setField(order, "member", member);
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "paidAmount", 10_000L);
        ReflectionTestUtils.setField(order, "createDate", LocalDateTime.now().minusDays(30));
        ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.now().plusDays(10)); // 항상 100% 구간

        when(orderPort.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderId(ORDER_ID))
                .thenReturn(List.of(mock(TicketPurChaseLog.class)));
        // 상태 선점·재고 복원 문장 — 기본은 선점 성공(구매 로그 1매 복원)
        when(orderStockPort.releaseOrder(any(), any(), anyList())).thenReturn(new ReleaseOutcome(true, 1L, true));
    }

    @Nested
    @DisplayName("취소 금액 일치 검증")
    class AmountMatch {

        @Test
        @DisplayName("요청 취소 금액 == 예상 환불액(100% 구간) → 통과")
        void matchingAmount_passes() {
            assertThatCode(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("요청 취소 금액이 예상 환불액과 다름(할인 전 원가 등을 잘못 보낸 경우) → TicketException")
        void mismatchingAmount_throws() {
            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 9_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("취소 금액과 결제 금액이 일치하지않습니다");
        }

        @Test
        @DisplayName("관람일 5일 전(80% 구간) → 요청 금액도 80%로 계산된 값과 일치해야 통과")
        void eightyPercentTier_requiresDiscountedAmount() {
            ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.now().plusDays(5));

            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .isInstanceOf(TicketException.class);

            assertThatCode(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 8_000L))
                    .doesNotThrowAnyException();
        }

        @ParameterizedTest(name = "관람일 {0}일 전 — {1}원 통과, 1원 적은 금액 거부")
        @CsvSource({"8, 9001", "5, 8001", "2, 7001"})
        @DisplayName("결제액 10,001원처럼 나누어떨어지지 않으면 올림한 금액만 통과하고 내림한 금액은 거부한다")
        void indivisibleAmount_acceptsOnlyRoundedUp(int daysLeft, long roundedUp) {
            ReflectionTestUtils.setField(order, "paidAmount", 10_001L);
            ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.now().plusDays(daysLeft));

            assertThatCode(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, roundedUp))
                    .doesNotThrowAnyException();

            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, roundedUp - 1))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("취소 금액과 결제 금액이 일치하지않습니다");
        }
    }

    @Nested
    @DisplayName("소비자 취소 사전 검증 — assertUserCancellable")
    class UserCancellable {

        @ParameterizedTest
        @EnumSource(value = TicketOrderStatus.class, names = {"PENDING", "FAIL", "CANCEL"})
        @DisplayName("SUCCESS가 아닌 주문 → 상태 가드에서 차단, 구매 로그는 읽지 않는다")
        void nonSuccess_throws(TicketOrderStatus status) {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", status);

            assertThatThrownBy(() -> paymentTransactionService.assertUserCancellable(ORDER_ID, MEMBER_ID))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 취소할 수 있습니다. 현재 상태: " + status);
            verify(ticketPurchaseLogPort, never()).findByOrder_OrderId(anyLong());
        }

        @Test
        @DisplayName("SUCCESS 주문이라도 다른 회원이면 차단")
        void success_otherMember_throws() {
            assertThatThrownBy(() -> paymentTransactionService.assertUserCancellable(ORDER_ID, 1234L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("주문 회원과 요청 회원이 일치하지 않습니다");
        }

        @Test
        @DisplayName("SUCCESS 주문·본인·구매 로그 있음 → 주문을 돌려준다")
        void success_owner_returnsOrder() {
            assertThat(paymentTransactionService.assertUserCancellable(ORDER_ID, MEMBER_ID)).isSameAs(order);
        }
    }

    @Nested
    @DisplayName("사전 검증 순서")
    class PreconditionChecks {

        @Test
        @DisplayName("PENDING 주문 → 금액과 무관하게 즉시 TicketException")
        void pendingOrder_throwsRegardlessOfAmount() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 취소할 수 있습니다");
        }

        @Test
        @DisplayName("회원 불일치 → TicketException")
        void memberMismatch_throws() {
            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, 12345L, 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("주문 회원과 요청 회원이 일치하지 않습니다");
        }

        @Test
        @DisplayName("구매 티켓 내역 없음 → TicketException")
        void noPurchaseLogs_throws() {
            when(ticketPurchaseLogPort.findByOrder_OrderId(ORDER_ID)).thenReturn(List.of());

            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("실제 구매 티켓 내역이 없습니다");
        }

        @Test
        @DisplayName("이미 티켓 수령 처리된 주문 → 금액과 무관하게 즉시 TicketException(task.md 6번)")
        void ticketAlreadyReceived_throwsRegardlessOfAmount() {
            ReflectionTestUtils.setField(order, "ticketReceived", true);

            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 티켓을 수령 처리한 주문은 취소할 수 없습니다");
        }

        @Test
        @DisplayName("공연이 이미 시작됨(enableDate 경과) → 금액과 무관하게 즉시 TicketException(task.md 6번)")
        void performanceAlreadyStarted_throwsRegardlessOfAmount() {
            ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.now().minusMinutes(1));

            assertThatThrownBy(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("공연이 이미 시작되어 취소할 수 없습니다");
        }

        @Test
        @DisplayName("enableDate가 없는 예외적 주문 → 취소 가능 여부 게이트에서는 막지 않는다(정책 계산 불가 시 보수적 기본값과 같은 취지)")
        void nullEnableDate_doesNotBlockCancellability() {
            ReflectionTestUtils.setField(order, "enableDate", null);

            // calculateRefundAmount도 enableDate=null이면 100%를 반환하므로 10_000L과 일치해 통과한다
            assertThatCode(() ->
                    paymentTransactionService.validateForCancel(ORDER_ID, MEMBER_ID, 10_000L))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("calculateExpectedCancelAmount — 취소 예상 금액 GET 조회(§ previewCancelAmount) 전용 계산")
    class CalculateExpectedCancelAmount {

        @Test
        @DisplayName("SUCCESS 주문(100% 구간) → expectedRefundAmount=환불정책 계산값, currentCancelableAmount=paidAmount, memberId=조회 회원")
        void success_returnsPolicyAmountAndPaidAmount() {
            var preview = paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, MEMBER_ID);

            org.assertj.core.api.Assertions.assertThat(preview.expectedRefundAmount()).isEqualTo(10_000L);
            org.assertj.core.api.Assertions.assertThat(preview.currentCancelableAmount()).isEqualTo(10_000L);
            org.assertj.core.api.Assertions.assertThat(preview.memberId()).isEqualTo(MEMBER_ID);
        }

        @Test
        @DisplayName("관람일 5일 전(80% 구간) → expectedRefundAmount만 80%로 줄고 currentCancelableAmount는 그대로 전액")
        void eightyPercentTier_onlyRefundAmountDiscounted() {
            ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.now().plusDays(5));

            var preview = paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, MEMBER_ID);

            org.assertj.core.api.Assertions.assertThat(preview.expectedRefundAmount()).isEqualTo(8_000L);
            org.assertj.core.api.Assertions.assertThat(preview.currentCancelableAmount()).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("이미 티켓 수령 처리된 주문 → assertCancellable을 공유하므로 조회 단계에서도 즉시 TicketException(task.md 6번)")
        void ticketAlreadyReceived_throws() {
            ReflectionTestUtils.setField(order, "ticketReceived", true);

            assertThatThrownBy(() ->
                    paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, MEMBER_ID))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 티켓을 수령 처리한 주문은 취소할 수 없습니다");
        }

        @Test
        @DisplayName("validateForCancel과 동일한 사전 검증을 공유한다 — PENDING 주문 → TicketException")
        void pendingOrder_throws() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

            assertThatThrownBy(() ->
                    paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, MEMBER_ID))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("결제 확인이 완료된 주문만 취소할 수 있습니다");
        }

        @Test
        @DisplayName("회원 불일치 → TicketException")
        void memberMismatch_throws() {
            assertThatThrownBy(() ->
                    paymentTransactionService.calculateExpectedCancelAmount(ORDER_ID, 12345L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("주문 회원과 요청 회원이 일치하지 않습니다");
        }
    }

    @Nested
    @DisplayName("confirmFail — 결제대기 취소는 일수 비율과 무관하게 전액 환불로 기록한다")
    class ConfirmFailFullRefund {

        @Test
        @DisplayName("confirmFail 호출 시 order.cancelAmount=paidAmount(전액), paidAmount=0으로 확정된다")
        void confirmFail_recordsFullRefund() {
            TicketDate ticketDate = mock(TicketDate.class);
            when(ticketDate.getId()).thenReturn(5L);
            ReflectionTestUtils.setField(order, "ticketDate", ticketDate);

            when(ticketPurchaseLogPort.findByOrder_OrderId(ORDER_ID)).thenReturn(List.of());

            paymentTransactionService.confirmFail(ORDER_ID);

            org.assertj.core.api.Assertions.assertThat(order.getTicketOrderStatus())
                    .isEqualTo(TicketOrderStatus.FAIL);
            org.assertj.core.api.Assertions.assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            org.assertj.core.api.Assertions.assertThat(order.getPaidAmount()).isZero();
        }
    }

    @Nested
    @DisplayName("webhookConfirmCancel — PortOne이 실제로 확정한 취소 금액을 검증 후 반영한다")
    class WebhookConfirmCancel {

        private TicketDate ticketDate;

        @BeforeEach
        void setUpTicketDate() {
            ticketDate = mock(TicketDate.class);
            when(ticketDate.getId()).thenReturn(5L);
            ReflectionTestUtils.setField(order, "ticketDate", ticketDate);
        }

        @Test
        @DisplayName("PortOne 실제 취소 금액 == 정책상 예상 환불액(100% 구간) → 그대로 확정")
        void matchingActualAmount_recordsAsIs() {
            LocalDateTime cancelledAt = LocalDateTime.now();

            paymentTransactionService.webhookConfirmCancel(ORDER_ID, cancelledAt, 10_000L);

            org.assertj.core.api.Assertions.assertThat(order.getTicketOrderStatus())
                    .isEqualTo(TicketOrderStatus.CANCEL);
            org.assertj.core.api.Assertions.assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            org.assertj.core.api.Assertions.assertThat(order.getPaidAmount()).isZero();
        }

        @Test
        @DisplayName("PortOne 실제 취소 금액이 정책상 예상 환불액과 달라도 예외 없이 PortOne 금액을 그대로 반영한다")
        void mismatchingActualAmount_stillProceedsWithActualAmount() {
            // 관람일 10일 이상 남아 정책상 100%(10_000원)이 기대되지만, PortOne은 9_000원만 취소 처리했다고 가정
            LocalDateTime cancelledAt = LocalDateTime.now();

            paymentTransactionService.webhookConfirmCancel(ORDER_ID, cancelledAt, 9_000L);

            org.assertj.core.api.Assertions.assertThat(order.getTicketOrderStatus())
                    .isEqualTo(TicketOrderStatus.CANCEL);
            org.assertj.core.api.Assertions.assertThat(order.getCancelAmount()).isEqualTo(9_000L);
            org.assertj.core.api.Assertions.assertThat(order.getPaidAmount()).isEqualTo(1_000L);
        }

        @Test
        @DisplayName("SUCCESS 상태가 아니면 금액과 무관하게 즉시 TicketException")
        void nonSuccessStatus_throwsRegardlessOfAmount() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);
            when(orderStatusTransitionService.assertTransition(TicketOrderStatus.PENDING, OrderEvent.CANCEL))
                    .thenThrow(new InvalidOrderStatusTransitionException("허용되지 않는 전이"));

            assertThatThrownBy(() ->
                    paymentTransactionService.webhookConfirmCancel(ORDER_ID, LocalDateTime.now(), 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("취소 처리 불가 상태");
        }

        @Test
        @DisplayName("다른 경로가 먼저 CANCEL로 바꿔 선점(조건부 UPDATE)이 0행이면 — 문장이 아무것도 쓰지 않음 — 예외로 끝난다")
        void statusClaimedByOtherPath_doesNotRestoreStock() {
            when(orderStockPort.releaseOrder(any(), eq(TicketOrderStatus.SUCCESS), anyList()))
                    .thenReturn(new ReleaseOutcome(false, 0L, false));

            assertThatThrownBy(() ->
                    paymentTransactionService.webhookConfirmCancel(ORDER_ID, LocalDateTime.now(), 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("다른 경로가 먼저 상태를 바꿈");
        }
    }

    @Nested
    @DisplayName("confirmCancel — 상태 선점과 재고 복원을 한 문장으로, 읽은 시점 상태를 선점 조건으로 넘긴다")
    class ConfirmCancelClaim {

        @BeforeEach
        void setUpTicketDate() {
            TicketDate ticketDate = mock(TicketDate.class);
            when(ticketDate.getId()).thenReturn(5L);
            ReflectionTestUtils.setField(order, "ticketDate", ticketDate);
        }

        @Test
        @DisplayName("선점 성공 → SUCCESS일 때만 CANCEL로 바꾸는 문장 한 번, 결과에 회차·복원 수량")
        void claimed_restoresStock() {
            var result = paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 10_000L);

            verify(orderStockPort).releaseOrder(same(order), eq(TicketOrderStatus.SUCCESS), anyList());
            verify(orderPort, never()).updateStatusIfCurrent(any(), any(), any());
            org.assertj.core.api.Assertions.assertThat(order.getTicketOrderStatus())
                    .isEqualTo(TicketOrderStatus.CANCEL);
            org.assertj.core.api.Assertions.assertThat(result.ticketDateId()).isEqualTo(5L);
            org.assertj.core.api.Assertions.assertThat(result.restoredCount()).isEqualTo(1L);
        }

        @Test
        @DisplayName("쓰기 문장에는 도메인 메서드로 이미 바꾼 주문(CANCEL·취소 시각)을 넘긴다")
        void restoresStockAfterCancellingOrder() {
            java.util.concurrent.atomic.AtomicReference<TicketOrderStatus> statusAtRestore =
                    new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<LocalDateTime> cancelAtAtRestore =
                    new java.util.concurrent.atomic.AtomicReference<>();
            when(orderStockPort.releaseOrder(any(), any(), anyList())).thenAnswer(inv -> {
                Order released = inv.getArgument(0);
                statusAtRestore.set(released.getTicketOrderStatus());
                cancelAtAtRestore.set(released.getCancelAt());
                return new ReleaseOutcome(true, 1L, true);
            });

            paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 10_000L);

            org.assertj.core.api.Assertions.assertThat(statusAtRestore.get()).isEqualTo(TicketOrderStatus.CANCEL);
            org.assertj.core.api.Assertions.assertThat(cancelAtAtRestore.get()).isNotNull();
        }

        @Test
        @DisplayName("동시에 들어온 웹훅이 먼저 취소해 선점이 0행이면(문장이 재고를 복원하지 않음) 예외로 끝난다")
        void claimedByOtherPath_doesNotRestoreStock() {
            when(orderStockPort.releaseOrder(any(), eq(TicketOrderStatus.SUCCESS), anyList()))
                    .thenReturn(new ReleaseOutcome(false, 0L, false));

            assertThatThrownBy(() -> paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 10_000L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("다른 경로가 먼저 상태를 바꿈");
        }
    }
}
