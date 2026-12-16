package com.yeogong.demo.payment.policy;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.Arrays;
import java.util.List;

/**
 * task.md 3번 — {@code GET /notice/refund-policy} 응답.
 * {@link com.yeogong.demo.payment.entity.Order#calculateRefundAmount}가 실제 환불 계산에 쓰는
 * {@link RefundPolicy} 코드 상수를 그대로 노출해, 관리자가 취소/환불 규정
 * 공지에 수기로 적어두던 표와 실제 계산 로직이 시간이 지나며 어긋나는 문제를 없앤다.
 */
@Getter
@Schema(description = "환불 비율 정책 조회 응답")
public class RefundPolicyResponse {

    @Schema(description = "관람일까지 남은 일수 구간별 환불 비율 티어 (남은 일수가 큰 구간부터)")
    private final List<RefundPolicyTierDto> tiers;

    @Schema(description = "공연 시작 이후 취소 시 환불 비율(%) — 항상 0")
    private final long afterPerformanceStartedPercent;

    @Schema(description = "예매 후 이 시간(시간 단위) 이내 취소면 유예시간 예외 적용 대상")
    private final int gracePeriodHours;

    @Schema(description = "유예시간 예외가 적용되려면 관람일까지 최소 이만큼(일) 남아 있어야 함")
    private final int gracePeriodMinDaysBeforePerformance;

    @Schema(description = "사람이 읽는 형태로 렌더링한 안내 문구 — 취소/환불 규정 공지에 자동으로 덧붙는 것과 동일")
    private final String description;

    private RefundPolicyResponse(List<RefundPolicyTierDto> tiers, long afterPerformanceStartedPercent,
                                  int gracePeriodHours, int gracePeriodMinDaysBeforePerformance, String description) {
        this.tiers = tiers;
        this.afterPerformanceStartedPercent = afterPerformanceStartedPercent;
        this.gracePeriodHours = gracePeriodHours;
        this.gracePeriodMinDaysBeforePerformance = gracePeriodMinDaysBeforePerformance;
        this.description = description;
    }

    public static RefundPolicyResponse current() {
        List<RefundPolicyTierDto> tiers = Arrays.stream(RefundPolicy.values())
                .map(RefundPolicyTierDto::from)
                .toList();
        return new RefundPolicyResponse(
                tiers,
                RefundPolicy.AFTER_PERFORMANCE_STARTED_PERCENT,
                RefundPolicy.GRACE_PERIOD_HOURS,
                RefundPolicy.GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE,
                RefundPolicy.describe());
    }
}
