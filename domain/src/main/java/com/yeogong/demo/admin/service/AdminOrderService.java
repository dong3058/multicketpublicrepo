package com.yeogong.demo.admin.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.admin.port.AdminPort;
import com.yeogong.demo.admin.dto.AdminOrderDetailResponse;
import com.yeogong.demo.admin.dto.AdminOrderListDto;
import com.yeogong.demo.admin.dto.AdminOrderListRequest;
import com.yeogong.demo.admin.dto.AdminOrderListResponse;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.dto.AdminOrderRefundRequest;
import com.yeogong.demo.payment.dto.PaymentCancelResponse;
import com.yeogong.demo.payment.pending.PendingOrderCancellationService;
import com.yeogong.demo.payment.service.PaymentMethodResolutionService;
import com.yeogong.demo.payment.service.PaymentService;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자 콘솔에서 특정 회원의 구매/주문 내역을 조회하고, 관리자 권한으로 직접 취소·환불 처리하는 서비스.
 *
 * <p>실제 취소/환불 로직은 새로 만들지 않고 기존 통로를 재사용한다 — PENDING 취소는
 * {@link PendingOrderCancellationService}(PENDING 만료 배치와 동일한 서비스), SUCCESS→CANCEL
 * 환불은 {@link PaymentService#adminCancelPayment}(일반 회원 취소와 같은 검증·PortOne 호출
 * 흐름, requester만 Admin)를 그대로 위임한다.</p>
 */
@Service
@RequiredArgsConstructor
public class AdminOrderService {

    private final AdminPort adminPort;
    private final OrderPort orderPort;
    private final PaymentMethodResolutionService paymentMethodResolutionService;
    private final PendingOrderCancellationService pendingOrderCancellationService;
    private final PaymentTransactionService paymentTransactionService;
    private final PaymentService paymentService;

    /**
     * 목록 항목의 paymentMethod는 repository 프로젝션 단계에서
     * order.paymentMethod(결제 확정 시점에 저장된 값)를 먼저 채워서 온다. 그게 null인 경우
     * (이 컬럼이 생기기 전 과거 주문)에 한해서만 PortOne 실시간 조회로 보충한다 — 전부 다시
     * 조회하던 예전 방식보다 PortOne 호출 수가 줄어든다.
     */
    @Transactional(readOnly = true)
    public AdminOrderListResponse getMemberOrderList(AdminOrderListRequest request) {
        AdminOrderListResponse response = adminPort.getMemberOrderList(request);
        for (AdminOrderListDto dto : response.getData()) {
            if (dto.getPaymentMethod() == null) {
                dto.assignPaymentMethod(paymentMethodResolutionService.resolveLabel(dto.getPaymentId()));
            }
        }
        return response;
    }

    @Transactional(readOnly = true)
    public AdminOrderDetailResponse getOrderDetail(Long orderId) {
        Order order = orderPort.findById(orderId)
                .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));
        // order.getPaymentMethod()에 이미 값이 있으면(결제 확정 시점에 저장됨) 그대로 쓰고,
        // 없으면(과거 주문) PortOne 실시간 조회로 보충한다.
        String paymentMethod = order.getPaymentMethod() != null
                ? order.getPaymentMethod()
                : paymentMethodResolutionService.resolveLabel(order.getPaymentKey());
        return AdminOrderDetailResponse.of(order, paymentMethod);
    }

    /**
     * PENDING 주문을 관리자 권한으로 취소한다 — PENDING 만료 배치/큐 컨슈머가 쓰는
     * {@link PendingOrderCancellationService}를 그대로 재사용한다(PortOne 결제 기록 유무에 따른
     * 분기, 락 선점 등 "혹시 모를 상황에 대한 방어 로직"을 여기 다시 구현하지 않기 위해서다).
     */
    public void cancelPendingOrder(Long orderId) {
        TicketOrderStatus status = paymentTransactionService.getOrderStatus(orderId);
        if (status != TicketOrderStatus.PENDING) {
            throw new TicketException("PENDING 상태의 주문만 취소할 수 있습니다. 현재 상태: " + status);
        }
        pendingOrderCancellationService.tryExpirePendingOrder(orderId);
    }

    public PaymentCancelResponse refundOrder(Long orderId, AdminOrderRefundRequest request) {
        return paymentService.adminCancelPayment(orderId, request);
    }
}
