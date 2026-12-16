package com.yeogong.demo.settlement;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * 정산 근거를 그대로 남기는 메모 — 총 판매금액(성공 결제금액)/총 취소금액/수수료율/최종 정산금액을
 * 정산 생성 시점 스냅샷으로 보관한다. 수수료율이 나중에 바뀌어도 이미 만든 정산은 당시 비율 그대로
 * 남는다. {@link #toDescription}이 만드는 문장은 관리자 조회용 표시 전용이다 — 이니시스 "지급요청"
 * API에는 별도 사유/메모 필드가 없다.
 */
@Embeddable
@Getter
@NoArgsConstructor
public class SettlementMemo {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 총 판매금액 — 할인 적용 후 실제 결제 확정 금액 합계(부분 환불분은 이미 빠져 있다). */
    @Column(name = "total_success_amount")
    private Long totalSuccessAmount;

    @Column(name = "total_cancel_amount")
    private Long totalCancelAmount;

    /** 정산 당시 적용한 수수료율(%) — 예: 6.50. 플랫폼·PG 수수료를 나누지 않은 단일 비율이다. */
    @Column(name = "fee_rate", precision = 5, scale = 2)
    private BigDecimal feeRate;

    @Column(name = "final_amount")
    private Long finalAmount;

    public SettlementMemo(Long totalSuccessAmount, Long totalCancelAmount, BigDecimal feeRate, Long finalAmount) {
        this.totalSuccessAmount = totalSuccessAmount;
        this.totalCancelAmount = totalCancelAmount;
        this.feeRate = feeRate;
        this.finalAmount = finalAmount;
    }

    /**
     * 정산 당시 수수료율로 메모를 만든다 — 수수료 = 총 판매금액 × 수수료율(원 미만 절사),
     * 최종 정산금액 = 총 판매금액 - 수수료. 절사 방향은 창작자에게 불리하지 않은 쪽(수수료를 덜 떼는 쪽)이다.
     */
    public static SettlementMemo calculate(long totalSuccessAmount, long totalCancelAmount, BigDecimal feeRate) {
        long feeAmount = calculateFee(totalSuccessAmount, feeRate);
        return new SettlementMemo(totalSuccessAmount, totalCancelAmount, feeRate, totalSuccessAmount - feeAmount);
    }

    /** 수수료 = 금액 × 수수료율(%), 원 미만 절사 — 창작자 예매자 화면의 예상 수수료 표시도 같은 식을 쓴다. */
    public static long calculateFee(long totalSuccessAmount, BigDecimal feeRate) {
        return BigDecimal.valueOf(totalSuccessAmount)
                .multiply(feeRate)
                .divide(HUNDRED, 0, RoundingMode.DOWN)
                .longValueExact();
    }

    /** 수수료 금액 — finalAmount 계산에 이미 반영된 값을 역산한다. */
    public Long getFeeAmount() {
        return totalSuccessAmount - finalAmount;
    }

    public String toDescription(String performanceTitle, LocalDateTime enableDate) {
        return String.format(
                "%s %s 회차 - 총 판매금액 %,d원, 총 취소금액 %,d원, 수수료율 %s%%(수수료 %,d원) 적용 후 최종 정산금액 %,d원",
                performanceTitle, enableDate, totalSuccessAmount, totalCancelAmount,
                feeRate.stripTrailingZeros().toPlainString(), getFeeAmount(), finalAmount);
    }
}
