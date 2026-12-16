package com.yeogong.demo.payment.policy;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
@Schema(description = "환불 비율 티어 하나 — 관람일까지 남은 일수 구간과 그 구간의 환불 비율")
public class RefundPolicyTierDto {

    @Schema(description = "이 티어 설명(사람이 읽는 문구)", example = "관람일 9일~7일 전까지")
    private final String label;

    @Schema(description = "관람일까지 남은 일수 하한(포함)", example = "7")
    private final int minDaysUntilPerformance;

    @Schema(description = "관람일까지 남은 일수 상한(포함) — 상한이 없는 최상위 티어는 null", example = "9")
    private final Integer maxDaysUntilPerformance;

    @Schema(description = "이 구간에서 취소 시 환불되는 비율(%)", example = "90")
    private final long refundPercent;

    private RefundPolicyTierDto(String label, int minDaysUntilPerformance, Integer maxDaysUntilPerformance, long refundPercent) {
        this.label = label;
        this.minDaysUntilPerformance = minDaysUntilPerformance;
        this.maxDaysUntilPerformance = maxDaysUntilPerformance;
        this.refundPercent = refundPercent;
    }

    public static RefundPolicyTierDto from(RefundPolicy tier) {
        return new RefundPolicyTierDto(
                tier.getLabel(), tier.getMinDaysUntilPerformance(), tier.getMaxDaysUntilPerformance(), tier.getRefundPercent());
    }
}
