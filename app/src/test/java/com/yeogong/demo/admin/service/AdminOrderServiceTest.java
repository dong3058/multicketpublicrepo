package com.yeogong.demo.admin.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.admin.port.AdminPort;
import com.yeogong.demo.admin.dto.AdminOrderDetailResponse;
import com.yeogong.demo.admin.dto.AdminOrderListDto;
import com.yeogong.demo.admin.dto.AdminOrderListRequest;
import com.yeogong.demo.admin.dto.AdminOrderListResponse;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.pending.PendingOrderCancellationService;
import com.yeogong.demo.payment.dto.AdminOrderRefundRequest;
import com.yeogong.demo.payment.dto.PaymentCancelResponse;
import com.yeogong.demo.payment.service.PaymentMethodResolutionService;
import com.yeogong.demo.payment.service.PaymentService;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminOrderServiceTest {

    @Mock private AdminPort adminPort;
    @Mock private OrderPort orderPort;
    @Mock private PaymentMethodResolutionService paymentMethodResolutionService;
    @Mock private PendingOrderCancellationService pendingOrderCancellationService;
    @Mock private PaymentTransactionService paymentTransactionService;
    @Mock private PaymentService paymentService;

    @InjectMocks private AdminOrderService adminOrderService;

    // ════════════════════════════════════════════════════════════════════
    //  getMemberOrderList — 목록 조회 + PortOne 결제수단 실시간 enrichment
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getMemberOrderList — 저장된 결제수단이 없는 항목만 PortOne으로 보충한다")
    class GetMemberOrderListTests {

        @Test
        @DisplayName("repository 결과에 이미 결제수단(order.paymentMethod)이 있으면 PortOne을 호출하지 않고 그대로 쓴다")
        void alreadyHasPaymentMethod_doesNotCallResolver() {
            AdminOrderListRequest request = new AdminOrderListRequest();
            ReflectionTestUtils.setField(request, "memberId", 1L);
            AdminOrderListDto dto = new AdminOrderListDto(10L, "pay-1", null, "계좌이체", "홍길동", "hong@test.com", "010-1111-2222");
            AdminOrderListResponse repoResponse = new AdminOrderListResponse(List.of(dto), false);
            when(adminPort.getMemberOrderList(request)).thenReturn(repoResponse);

            AdminOrderListResponse result = adminOrderService.getMemberOrderList(request);

            assertThat(result.getData().get(0).getPaymentMethod()).isEqualTo("계좌이체");
            verify(paymentMethodResolutionService, never()).resolveLabel(any());
        }

        @Test
        @DisplayName("repository 결과에 결제수단이 없는(과거 주문) 항목은 PortOne 조회 결과로 보충한다")
        void noPaymentMethod_fallsBackToPortOneResolution() {
            AdminOrderListRequest request = new AdminOrderListRequest();
            ReflectionTestUtils.setField(request, "memberId", 1L);
            AdminOrderListDto dto = new AdminOrderListDto(10L, "pay-1", null, null, "홍길동", "hong@test.com", "010-1111-2222");
            AdminOrderListResponse repoResponse = new AdminOrderListResponse(List.of(dto), false);
            when(adminPort.getMemberOrderList(request)).thenReturn(repoResponse);
            when(paymentMethodResolutionService.resolveLabel("pay-1")).thenReturn("계좌이체");

            AdminOrderListResponse result = adminOrderService.getMemberOrderList(request);

            assertThat(result.getData()).hasSize(1);
            assertThat(result.getData().get(0).getPaymentMethod()).isEqualTo("계좌이체");
        }

        @Test
        @DisplayName("결제수단이 없고 PortOne 조회도 실패하면(부가 정보이므로) null인 채로 조회는 그대로 성공한다")
        void resolutionFails_paymentMethodStaysNullButListStillSucceeds() {
            AdminOrderListRequest request = new AdminOrderListRequest();
            ReflectionTestUtils.setField(request, "memberId", 1L);
            AdminOrderListDto dto = new AdminOrderListDto(10L, "pay-1", null, null, "홍길동", "hong@test.com", "010-1111-2222");
            when(adminPort.getMemberOrderList(request))
                    .thenReturn(new AdminOrderListResponse(List.of(dto), false));
            when(paymentMethodResolutionService.resolveLabel("pay-1")).thenReturn(null);

            AdminOrderListResponse result = adminOrderService.getMemberOrderList(request);

            assertThat(result.getData().get(0).getPaymentMethod()).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getOrderDetail — 주문 상세 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getOrderDetail — 주문 상세 조회")
    class GetOrderDetailTests {

        @Test
        @DisplayName("존재하지 않는 주문 ID이면 TicketException이 발생한다")
        void notFound_throwsTicketException() {
            when(orderPort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adminOrderService.getOrderDetail(999L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("주문을 찾을 수 없습니다");
        }

        @Test
        @DisplayName("주문에 이미 결제수단이 저장돼 있으면 PortOne을 호출하지 않고 그 값을 그대로 쓴다")
        void alreadyHasPaymentMethod_doesNotCallResolver() {
            Order order = buildOrder(1L, "pay-1");
            ReflectionTestUtils.setField(order, "paymentMethod", "계좌이체");
            when(orderPort.findById(1L)).thenReturn(Optional.of(order));

            AdminOrderDetailResponse result = adminOrderService.getOrderDetail(1L);

            assertThat(result.getOrderId()).isEqualTo(1L);
            assertThat(result.getPaymentMethod()).isEqualTo("계좌이체");
            verify(paymentMethodResolutionService, never()).resolveLabel(any());
        }

        @Test
        @DisplayName("주문에 결제수단이 없으면(과거 주문) PortOne 조회 결과로 채운 상세 응답을 반환한다")
        void noPaymentMethod_fallsBackToPortOneResolution() {
            Order order = buildOrder(1L, "pay-1");
            when(orderPort.findById(1L)).thenReturn(Optional.of(order));
            when(paymentMethodResolutionService.resolveLabel("pay-1")).thenReturn("계좌이체");

            AdminOrderDetailResponse result = adminOrderService.getOrderDetail(1L);

            assertThat(result.getOrderId()).isEqualTo(1L);
            assertThat(result.getPaymentMethod()).isEqualTo("계좌이체");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  cancelPendingOrder — PENDING 전용 관리자 취소
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("cancelPendingOrder — PENDING 주문만 취소를 허용한다")
    class CancelPendingOrderTests {

        @Test
        @DisplayName("PENDING 상태면 PendingOrderCancellationService에 위임한다")
        void pendingStatus_delegatesToPendingOrderCancellationService() {
            when(paymentTransactionService.getOrderStatus(1L)).thenReturn(TicketOrderStatus.PENDING);

            adminOrderService.cancelPendingOrder(1L);

            verify(pendingOrderCancellationService).tryExpirePendingOrder(1L);
        }

        @Test
        @DisplayName("PENDING이 아니면 TicketException이 발생하고 취소 로직은 호출되지 않는다")
        void nonPendingStatus_throwsAndDoesNotDelegate() {
            when(paymentTransactionService.getOrderStatus(1L)).thenReturn(TicketOrderStatus.SUCCESS);

            assertThatThrownBy(() -> adminOrderService.cancelPendingOrder(1L))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("PENDING 상태의 주문만");

            verify(pendingOrderCancellationService, never()).tryExpirePendingOrder(any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  refundOrder — SUCCESS→CANCEL 환불 위임
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("refundOrder — PaymentService.adminCancelPayment로 위임한다")
    class RefundOrderTests {

        @Test
        @DisplayName("orderId와 request를 그대로 전달하고 결과를 반환한다")
        void delegatesAndReturnsResult() {
            AdminOrderRefundRequest request = new AdminOrderRefundRequest();
            PaymentCancelResponse expected = new PaymentCancelResponse(
                    "pay-1", TicketOrderStatus.CANCEL, 45_000L, 5_000L, "카드", null, java.time.LocalDateTime.now());
            when(paymentService.adminCancelPayment(1L, request)).thenReturn(expected);

            PaymentCancelResponse result = adminOrderService.refundOrder(1L, request);

            assertThat(result).isSameAs(expected);
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private Order buildOrder(Long orderId, String paymentKey) {
        Member buyer = Member.builder().email("hong@test.com").nickName("홍길동").build();
        ReflectionTestUtils.setField(buyer, "name", "홍길동");
        ReflectionTestUtils.setField(buyer, "phoneNumber", "010-1111-2222");

        Performance performance = mock(Performance.class);
        when(performance.getId()).thenReturn(100L);
        when(performance.getTitle()).thenReturn("지킬앤하이드");

        Order order = new Order();
        ReflectionTestUtils.setField(order, "orderId", orderId);
        ReflectionTestUtils.setField(order, "paymentKey", paymentKey);
        ReflectionTestUtils.setField(order, "member", buyer);
        ReflectionTestUtils.setField(order, "performance", performance);
        ReflectionTestUtils.setField(order, "paidAmount", 10_000L);
        ReflectionTestUtils.setField(order, "cancelAmount", 0L);
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);
        return order;
    }
}
