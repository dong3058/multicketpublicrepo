package com.yeogong.demo.admin.dto;

import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "관리자 — 주문 상세 조회 응답")
public class AdminOrderDetailResponse {

    @Schema(description = "주문 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long orderId;

    @Schema(description = "예매번호 (PortOne paymentId)", example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String paymentId;

    @Schema(description = "예매일 (결제 확정 시각). 아직 결제가 확정되지 않은 주문(PENDING 등)은 null.")
    private final LocalDateTime paidAt;

    @Schema(description = "결제 수단 — PortOne에 실시간 조회한 결과. PortOne에 아직 결제 기록이 없으면 null.",
            example = "카드")
    private final String paymentMethod;

    @Schema(description = "예매자 이름 — 결제한 회원 본인과 다를 수 있다(예매 시 예매자 정보를 별도로 " +
            "입력하지 않은 주문은 결제한 회원 본인 이름이 대신 채워진다)", example = "홍길동")
    private final String buyerName;

    @Schema(description = "예매자 이메일", example = "hong@example.com")
    private final String buyerEmail;

    @Schema(description = "예매자 전화번호 (마스킹 없이 그대로 제공)", example = "010-1234-5678")
    private final String buyerPhoneNumber;

    @Schema(description = "공연 ID", example = "1")
    private final Long performanceId;

    @Schema(description = "공연 제목", example = "지킬앤하이드")
    private final String performanceTitle;

    @Schema(description = "예매 회차 일시")
    private final LocalDateTime enableDate;

    @Schema(description = "주문 상태 (PENDING / SUCCESS / FAIL / CANCEL)")
    private final TicketOrderStatus ticketOrderStatus;

    @Schema(description = "할인금 — 주문 생성 시점에 실제 계산돼 저장된 값. 이 필드가 생기기 전(과거)에 " +
            "생성된 주문만 할인 종류/값을 바탕으로 한 추정치로 대체된다")
    private final Long discountAmount;

    @Schema(description = "할인 적용 후 최종 결제금액 (취소 여부와 무관하게 구매 확정 시점 금액)")
    private final Long finalPaymentAmount;

    @Schema(description = "환불금 (누적 취소 금액). 취소 이력이 없으면 0")
    private final Long refundAmount;

    @Schema(description = "환불 일시. 취소 이력이 없으면 null")
    private final LocalDateTime refundAt;

    private AdminOrderDetailResponse(Long orderId, String paymentId, LocalDateTime paidAt, String paymentMethod,
                                     String buyerName, String buyerEmail, String buyerPhoneNumber,
                                     Long performanceId, String performanceTitle, LocalDateTime enableDate,
                                     TicketOrderStatus ticketOrderStatus, Long discountAmount,
                                     Long finalPaymentAmount, Long refundAmount, LocalDateTime refundAt) {
        this.orderId = orderId;
        this.paymentId = paymentId;
        this.paidAt = paidAt;
        this.paymentMethod = paymentMethod;
        this.buyerName = buyerName;
        this.buyerEmail = buyerEmail;
        this.buyerPhoneNumber = buyerPhoneNumber;
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.enableDate = enableDate;
        this.ticketOrderStatus = ticketOrderStatus;
        this.discountAmount = discountAmount;
        this.finalPaymentAmount = finalPaymentAmount;
        this.refundAmount = refundAmount;
        this.refundAt = refundAt;
    }

    public static AdminOrderDetailResponse of(Order order, String paymentMethod) {
        return new AdminOrderDetailResponse(
                order.getOrderId(),
                order.getPaymentKey(),
                order.getPaidAt(),
                paymentMethod,
                order.resolveBuyerName(),
                order.resolveBuyerEmail(),
                order.resolveBuyerPhoneNumber(),
                order.getPerformance().getId(),
                order.getPerformance().getTitle(),
                order.getEnableDate(),
                order.getTicketOrderStatus(),
                order.resolveDiscountAmount(),
                order.getOriginalPaidAmount(),
                order.getCancelAmount(),
                order.getCancelAt()
        );
    }
}
