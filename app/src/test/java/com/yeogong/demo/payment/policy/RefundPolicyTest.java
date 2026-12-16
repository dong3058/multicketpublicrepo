package com.yeogong.demo.payment.policy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link RefundPolicy#resolvePercent(long)} — {@code Order.refundRatePercent()}가 위임하는
 * 실제 계산 로직. 경계값 10/9~7/6~3/2~1일을 검증하고, 관람일 당일은 티어가 없다.
 */
class RefundPolicyTest {

    @Test
    @DisplayName("관람일 10일 이상 전 → 100%")
    void tenOrMoreDaysBefore_hundredPercent() {
        assertThat(RefundPolicy.resolvePercent(10)).isEqualTo(100L);
        assertThat(RefundPolicy.resolvePercent(30)).isEqualTo(100L);
    }

    @Test
    @DisplayName("관람일 9일~7일 전 → 90%")
    void sevenToNineDaysBefore_ninetyPercent() {
        assertThat(RefundPolicy.resolvePercent(9)).isEqualTo(90L);
        assertThat(RefundPolicy.resolvePercent(7)).isEqualTo(90L);
    }

    @Test
    @DisplayName("관람일 6일~3일 전 → 80%")
    void threeToSixDaysBefore_eightyPercent() {
        assertThat(RefundPolicy.resolvePercent(6)).isEqualTo(80L);
        assertThat(RefundPolicy.resolvePercent(3)).isEqualTo(80L);
    }

    @Test
    @DisplayName("관람일 2일~1일 전 → 70%")
    void oneToTwoDaysBefore_seventyPercent() {
        assertThat(RefundPolicy.resolvePercent(2)).isEqualTo(70L);
        assertThat(RefundPolicy.resolvePercent(1)).isEqualTo(70L);
    }

    @Test
    @DisplayName("관람일 당일(0일) → 해당 티어 없음, 환불 없음(당일 취소 자체는 Order.assertCancellableAt이 막는다)")
    void sameDay_noTier() {
        assertThat(RefundPolicy.resolvePercent(0)).isEqualTo(RefundPolicy.AFTER_PERFORMANCE_STARTED_PERCENT);
    }

    @Test
    @DisplayName("describe()는 모든 티어와 유예시간 예외를 문구에 포함한다")
    void describe_containsAllTiersAndGraceException() {
        String text = RefundPolicy.describe();

        for (RefundPolicy tier : RefundPolicy.values()) {
            assertThat(text).contains(tier.getLabel()).contains(tier.getRefundPercent() + "%");
        }
        assertThat(text).contains(RefundPolicy.GRACE_PERIOD_HOURS + "시간");
        assertThat(text).contains(RefundPolicy.GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE + "일");
    }

    @Test
    @DisplayName("RefundPolicyResponse.current()는 티어 개수만큼 항목을 담고 부가 정책 값도 함께 노출한다")
    void refundPolicyResponse_current_exposesTiersAndConstants() {
        RefundPolicyResponse response = RefundPolicyResponse.current();

        assertThat(response.getTiers()).hasSize(RefundPolicy.values().length);
        assertThat(response.getAfterPerformanceStartedPercent()).isEqualTo(RefundPolicy.AFTER_PERFORMANCE_STARTED_PERCENT);
        assertThat(response.getGracePeriodHours()).isEqualTo(RefundPolicy.GRACE_PERIOD_HOURS);
        assertThat(response.getGracePeriodMinDaysBeforePerformance())
                .isEqualTo(RefundPolicy.GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE);
    }
}
