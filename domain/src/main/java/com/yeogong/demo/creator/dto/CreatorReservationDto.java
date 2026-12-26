package com.yeogong.demo.creator.dto;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.settlement.SettlementMemo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
public class CreatorReservationDto {

    @Schema(description = "예매번호(PortOne 결제 ID)")
    private final String paymentId;

    @Schema(description = "예매자 이메일. 탈퇴한 회원이면 주문 시 입력한 예매자 이메일")
    private final String email;

    @Schema(description = "예매자 전화번호 (마스킹). 탈퇴한 회원이면 주문 시 입력한 예매자 연락처", example = "010-****-5678")
    private final String maskedPhone;

    @Schema(description = "선택옵션 — 공연 날짜/시간")
    private final LocalDateTime enableDate;

    @Schema(description = "수량 — 해당 주문의 티켓 수량 합계(예매 시점 원래 수량, 취소 주문도 원래 매수)")
    private final Long totalTicketCount;

    @Schema(description = "할인가 — 주문 생성 시점에 실제 계산돼 저장된 할인 금액. 이 필드가 생기기 전(과거)에 " +
            "생성된 주문은 값이 없어 0으로 내려간다")
    private final Long discountAmount;

    @Schema(description = "결제금액 — 할인까지 반영된 최종 결제 금액. 취소 여부와 무관하게 " +
            "원래 결제됐던 총액을 나타낸다(취소 시에도 환불액과 합치면 이 값이 된다)")
    private final Long paymentAmount;

    @Schema(description = "환불금액 — 취소로 환불된 금액 (취소 건이 아니면 0)")
    private final Long refundAmount;

    @Schema(description = "취소수수료 — 취소 시점의 관람일 기준 환불 비율 정책에 따라 환불되지 않고 남은 금액" +
            "(paymentAmount - refundAmount, 취소 건이 아니면 0). order.paidAmount에 이미 반영된 값을 그대로 쓴다")
    private final Long cancelFee;

    @Schema(description = "수수료율(%) — 정산 수수료율과 같은 값", example = "6.5")
    private final BigDecimal feeRate;

    @Schema(description = "수수료 — 정산 대상 금액(order.paidAmount) × 수수료율(원 미만 절사). " +
            "실제 Settlement 생성 로직과 동일한 계산식이다")
    private final Long platformFee;

    @Schema(description = "PG(결제대행)수수료 — 수수료를 단일 수수료율(feeRate)로 합친 뒤로는 항상 0. " +
            "하위 호환을 위해서만 남겨 둔다", deprecated = true)
    private final Long pgFee;

    @Schema(description = "주문일 — 예매(주문 생성) 일자")
    private final LocalDateTime orderCreatedDate;

    @Schema(description = "결제 상태 (원본 enum)")
    private final TicketOrderStatus ticketOrderStatus;

    @Schema(description = "최종정산금액 = order.paidAmount - 수수료. paidAmount는 취소 시 날짜 기반 " +
            "환불 비율이 이미 반영된 값이라 환불금액을 여기서 다시 빼지 않는다")
    private final Long finalSettlementAmount;

    @Schema(description = "적용된 할인별 수량 — 할인명 뒤에 매수를 붙이고 여러 개면 \" / \"로 구분한다. " +
            "취소 주문도 예매 시점 매수로 센다. 할인이 없으면 null", example = "국가유공자2 / 학생1")
    private String discountSummary;

    /**
     * @param paidAmount   order.paidAmount — SUCCESS 건은 결제 원금 그대로, CANCEL 건은 관람일 기준 환불 비율
     *                     정책이 반영된 환불 후 잔액(전액환불이면 0). {@code Order.cancelOrder(LocalDateTime, long)}이
     *                     취소 시점에 확정한 값이라 여기서 다시 계산하지 않는다.
     * @param cancelAmount order.cancelAmount — 취소로 환불된 금액(취소 건이 아니면 0). 마찬가지로
     *                     {@code Order.cancelOrder(LocalDateTime, long)}이 취소 시점에 확정한 값을 그대로 쓴다.
     *                     paymentAmount(할인가/결제금액)는 paidAmount + cancelAmount로 재구성한다 — 취소돼서
     *                     paidAmount가 줄어들어도 "원래 결제됐던 총액"은 두 값을 더하면 그대로 복원되기 때문이다.
     * @param discountAmount order.discountAmount — 주문 생성 시점에 실제 계산돼 저장된 할인 금액. 이 컬럼이
     *                     생기기 전에 생성된 과거 주문은 DB에 null로 남아있으므로, 쿼리 단계에서 0으로
     *                     coalesce한 값이 전달된다.
     * @param feeRate    수수료율(%) — {@code settlement.fee-rate} 설정값을 쿼리 상수로 그대로 전달받는다.
     *                     정산 대상 금액인 paidAmount에 적용한다(환불된 cancelAmount에는 적용하지 않는다 —
     *                     이미 고객에게 돌아간 돈이라 그 위에 수수료를 뗄 대상이 아니다).
     */
    public CreatorReservationDto(String paymentId, String email, String phoneNumber,
                                 LocalDateTime enableDate, Long totalTicketCount,
                                 Long paidAmount, Long cancelAmount, Long discountAmount,
                                 LocalDateTime orderCreatedDate, TicketOrderStatus ticketOrderStatus,
                                 BigDecimal feeRate) {
        this.paymentId = paymentId;
        this.email = email;
        this.maskedPhone = maskPhone(phoneNumber);
        this.enableDate = enableDate;
        this.totalTicketCount = totalTicketCount;
        this.orderCreatedDate = orderCreatedDate;
        this.ticketOrderStatus = ticketOrderStatus;
        this.discountAmount = discountAmount != null ? discountAmount : 0L;

        long paid = paidAmount != null ? paidAmount : 0L;
        long refund = cancelAmount != null ? cancelAmount : 0L;

        this.paymentAmount = paid + refund;
        this.refundAmount = refund;
        // 취소 건은 order.paidAmount(취소 시점에 날짜 기반 환불 비율까지 반영해 확정된 값)가 곧
        // "환불되지 않고 남은 금액"이라 별도 수수료율 없이 그대로 쓴다. SUCCESS 건은 취소 자체가
        // 없었으므로 0으로 고정한다(그렇지 않으면 paid 전액이 취소수수료로 잘못 표시된다).
        this.cancelFee = ticketOrderStatus == TicketOrderStatus.CANCEL ? paid : 0L;
        // paidAmount는 이미 환불분이 빠진 정산 대상 금액이므로, 수수료도 이 위에서 떼고
        // 최종정산금액도 여기서 바로 계산한다 — refundAmount를 다시 빼면 이중 차감이 된다.
        this.feeRate = feeRate;
        this.platformFee = SettlementMemo.calculateFee(paid, feeRate);
        this.pgFee = 0L;
        this.finalSettlementAmount = paid - this.platformFee;
    }

    /** 할인은 주문 하나에 여러 개일 수 있어, 주문당 한 행인 메인 조회와 따로 읽어 채운다. */
    public void assignDiscountSummary(String discountSummary) {
        this.discountSummary = discountSummary;
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return "****";
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() < 4) return "****";
        return "***-****-" + digits.substring(digits.length() - 4);
    }
}
