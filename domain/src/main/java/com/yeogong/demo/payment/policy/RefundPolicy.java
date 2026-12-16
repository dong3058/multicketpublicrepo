package com.yeogong.demo.payment.policy;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/**
 * task.md 3번 — 관람일까지 남은 일수에 따른 환불 비율 정책을 코드 상수 한 곳으로 모은 것.
 *
 * <p>기존에는 이 표가 {@code Order.refundRatePercent()} 안에만 하드코딩돼 있고, 사용자에게
 * 보여주는 취소/환불 규정 공지({@code Notice}, type=CANCEL_REFUND_PAID)의 본문은 관리자가 직접
 * 입력하는 자유 텍스트라 서로 완전히 분리돼 있었다 — 정책이 바뀌어 이 표를 수정해도 공지 문구는
 * 관리자가 별도로 손대지 않는 한 낡은 숫자를 계속 보여줄 수 있었다. 이제 실제 환불 계산
 * ({@link com.yeogong.demo.payment.entity.Order#calculateRefundAmount})과 조회 API
 * ({@code GET /notice/refund-policy}), 그리고 취소/환불 규정 공지에 자동으로 덧붙는 표
 * ({@code NoticeService#getCancelRefundNotice})가 전부 이 enum 하나를 참조한다 — 정책을 바꾸려면
 * 여기 값만 고치면 세 곳 모두 동시에 갱신된다.</p>
 */
@Schema(description = "관람일까지 남은 일수 구간별 환불 비율 티어")
@Getter
public enum RefundPolicy {

    TIER_100(10, null, 100, "관람일 10일 전까지"),
    TIER_90(7, 9, 90, "관람일 9일~7일 전까지"),
    TIER_80(3, 6, 80, "관람일 6일~3일 전까지"),
    TIER_70(1, 2, 70, "관람일 2일 전~1일 전까지");

    /** 이 티어가 적용되는 "관람일까지 남은 일수"의 하한(포함). */
    private final int minDaysUntilPerformance;

    /** 상한(포함) — 최상위 티어(TIER_100)는 상한이 없어 null. */
    private final Integer maxDaysUntilPerformance;

    private final long refundPercent;

    private final String label;

    RefundPolicy(int minDaysUntilPerformance, Integer maxDaysUntilPerformance, long refundPercent, String label) {
        this.minDaysUntilPerformance = minDaysUntilPerformance;
        this.maxDaysUntilPerformance = maxDaysUntilPerformance;
        this.refundPercent = refundPercent;
        this.label = label;
    }

    /** 관람일 당일·공연 시작 이후는 위 티어 표 밖의 값 — 환불 없음(당일 취소는 {@code Order.assertCancellableAt}이 막는다). */
    public static final long AFTER_PERFORMANCE_STARTED_PERCENT = 0L;

    /** 예매 후 이 시간(시간 단위) 이내에 취소하면, 관람일까지 {@link #GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE}일
     *  이상 남은 한도 내에서 티어 비율과 무관하게 전액 환불된다. */
    public static final int GRACE_PERIOD_HOURS = 24;

    /** 위 유예시간 예외가 적용되기 위한 "관람일까지 남은 일수"의 최소값. */
    public static final int GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE = 3;

    /**
     * 관람일까지 남은 일수에 해당하는 환불 비율(%)을 반환한다. 티어 구간은 1일부터 상한 없이 이어져 있어,
     * 1 미만(관람일 당일 0일, 호출 계약 위반인 음수)만 어떤 티어와도 맞지 않아 환불 없음이 된다.
     */
    public static long resolvePercent(long daysUntilPerformance) {
        for (RefundPolicy tier : values()) {
            boolean aboveMin = daysUntilPerformance >= tier.minDaysUntilPerformance;
            boolean withinMax = tier.maxDaysUntilPerformance == null || daysUntilPerformance <= tier.maxDaysUntilPerformance;
            if (aboveMin && withinMax) {
                return tier.refundPercent;
            }
        }
        return AFTER_PERFORMANCE_STARTED_PERCENT;
    }

    /**
     * 이 표를 사람이 읽는 안내 문구로 렌더링한다 — {@code NoticeService}가 CANCEL_REFUND_PAID 공고
     * 본문 뒤에 그대로 덧붙인다(task.md 3번, "공지 텍스트가 코드 상수와 연결되도록").
     */
    public static String describe() {
        StringBuilder sb = new StringBuilder("[환불 규정 안내 — 관람일 기준]\n");
        for (RefundPolicy tier : values()) {
            sb.append("- ").append(tier.label).append(": ").append(tier.refundPercent).append("% 환불\n");
        }
        sb.append("- 관람일 당일: 취소 불가\n");
        sb.append("- 예매 후 ").append(GRACE_PERIOD_HOURS).append("시간 이내에 취소하는 경우, 관람일 ")
                .append(GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE)
                .append("일 전까지는 위 비율과 무관하게 전액 환불됩니다.");
        return sb.toString();
    }
}
