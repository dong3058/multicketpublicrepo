package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 회차(enableDate) 하나에 대한 정산 요약. {@link ReservationOrderAggDto} 1행 = 세션 1개로 그대로 대응한다. */
@Getter
public class ReservationSessionSummaryDto {

    @Schema(description = "회차 날짜/시간")
    private final LocalDateTime enableDate;

    @Schema(description = "총 결제 금액(=정산 대상 금액) — order.paidAmount 합계. 취소 건은 날짜 기반 " +
            "환불 비율에 따라 환불되지 않고 남은 금액만 여기 포함된다")
    private final Long totalPaymentAmount;

    @Schema(description = "총 환불 금액 — 취소로 실제 환불된 금액 합계 (참고용 표시 항목, 정산액 계산에는 " +
            "쓰이지 않는다 — totalPaymentAmount에 이미 반영돼 있다)")
    private final Long totalRefundAmount;

    @Schema(description = "총 할인 금액 (참고용 표시 항목, 정산액 계산에는 쓰이지 않는다 — 할인은 " +
            "이미 totalPaymentAmount 계산 전에 반영돼 있다)")
    private final Long totalDiscountAmount;

    @Schema(description = "수수료율(%) — 정산 수수료율과 같은 값", example = "6.5")
    private final BigDecimal feeRate;

    @Schema(description = "총 수수료 — totalPaymentAmount(정산 대상 금액) × 수수료율(원 미만 절사). " +
            "실제 정산 배치(Settlement)와 동일한 계산식을 쓴다")
    private final Long totalPlatformFee;

    @Schema(description = "총 PG(결제대행) 수수료 — 수수료를 단일 수수료율(feeRate)로 합친 뒤로는 항상 0. " +
            "하위 호환을 위해서만 남겨 둔다", deprecated = true)
    private final Long totalPgFee;

    @Schema(description = "최종 정산 금액 = 총 결제 금액 - 총 수수료")
    private final Long finalSettlementAmount;

    private ReservationSessionSummaryDto(LocalDateTime enableDate, Long totalPaymentAmount,
                                         Long totalRefundAmount, Long totalDiscountAmount,
                                         BigDecimal feeRate, Long totalPlatformFee, Long totalPgFee,
                                         Long finalSettlementAmount) {
        this.enableDate = enableDate;
        this.totalPaymentAmount = totalPaymentAmount;
        this.totalRefundAmount = totalRefundAmount;
        this.totalDiscountAmount = totalDiscountAmount;
        this.feeRate = feeRate;
        this.totalPlatformFee = totalPlatformFee;
        this.totalPgFee = totalPgFee;
        this.finalSettlementAmount = finalSettlementAmount;
    }

    /**
     * agg는 이미 DB에서 회차(enableDate) 단위로 paidAmount/cancelAmount가 합산된 행이라, 상태별로
     * 다시 필터링하거나 여러 행을 묶을 필요가 없다 — 그대로 1:1로 세션 요약을 만든다.
     *
     * <p>취소 시 관람일 기준 환불 비율 정책에 따라 환불되지 않고 남은 금액은 이미
     * {@code agg.getPaidAmount()}(=totalPayment) 안에 포함돼 있다 — 취소된 주문도 상태를 나누지 않고
     * paidAmount를 그대로 합산하기 때문이다({@link ReservationOrderAggDto} 참고). totalRefund(실제
     * 환불로 나간 돈)는 이미 paidAmount 계산 시점에 빠져 있으므로 정산액에서 또 빼면 이중 차감이 된다 —
     * 여기서는 표시 전용으로만 들고, 정산액은 totalPayment에서 수수료(platformFee)만 뺀다.</p>
     */
    public static ReservationSessionSummaryDto from(ReservationOrderAggDto agg) {
        long totalPayment = agg.getPaidAmount() != null ? agg.getPaidAmount() : 0L;
        long totalRefund = agg.getCancelAmount() != null ? agg.getCancelAmount() : 0L;
        long totalPlatformFee = agg.getPlatformFee();
        long totalPgFee = agg.getPgFee();

        return new ReservationSessionSummaryDto(
                agg.getEnableDate(),
                totalPayment,
                totalRefund,
                agg.getDiscountAmount(),
                agg.getFeeRate(),
                totalPlatformFee,
                totalPgFee,
                totalPayment - totalPlatformFee - totalPgFee
        );
    }
}
