package com.yeogong.demo.payment.entity;

import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link Order#calculateRefundAmount(LocalDateTime)} — 관람일까지 남은 일수에 따른 환불 비율 계산 검증.
 *
 * <h3>정책</h3>
 * <table>
 *   <caption>취소 시점별 환불 비율</caption>
 *   <tr><td>관람일 10일 전까지</td><td>100%</td></tr>
 *   <tr><td>관람일 9일~7일 전까지</td><td>90%</td></tr>
 *   <tr><td>관람일 6일~3일 전까지</td><td>80%</td></tr>
 *   <tr><td>관람일 2일 전~1일 전까지</td><td>70%</td></tr>
 *   <tr><td>관람일 당일</td><td>취소 불가</td></tr>
 *   <tr><td>공연 시작 이후</td><td>0%</td></tr>
 * </table>
 * 단, 예매 후 24시간 이내 + 관람일 3일 전까지의 취소는 비율과 무관하게 전액 환불된다.
 */
class OrderTest {

    private Order buildDiscountedOrder(long paidAmount, long cancelAmount,
                                       DiscountType discountType, String discountValue) {
        Order order = new Order();
        ReflectionTestUtils.setField(order, "paidAmount", paidAmount);
        ReflectionTestUtils.setField(order, "cancelAmount", cancelAmount);
        ReflectionTestUtils.setField(order, "appliedDiscountType", discountType);
        ReflectionTestUtils.setField(order, "appliedDiscountValue", discountValue);
        return order;
    }

    private Order buildOrder(long paidAmount, LocalDateTime createDate, LocalDateTime enableDate) {
        Order order = new Order();
        ReflectionTestUtils.setField(order, "paidAmount", paidAmount);
        ReflectionTestUtils.setField(order, "cancelAmount", 0L);
        ReflectionTestUtils.setField(order, "createDate", createDate);
        ReflectionTestUtils.setField(order, "enableDate", enableDate);
        return order;
    }

    /** {@code calculateRefundAmount}로 계산한 정책상 환불액을 그대로 {@code cancelOrder(LocalDateTime, long)}에 반영한다. */
    private void cancelAtPolicyRate(Order order) {
        LocalDateTime now = LocalDateTime.now();
        order.cancelOrder(now, order.calculateRefundAmount(now));
    }

    @Nested
    @DisplayName("예매 후 24시간이 지난 뒤 취소 — 관람일까지 남은 일수에 따른 비율만 적용")
    class DayBasedTiers {

        @Test
        @DisplayName("관람일 10일 전까지 → 전액 환불(100%)")
        void tenOrMoreDaysBefore_fullRefund() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(10));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            assertThat(order.getPaidAmount()).isZero();
        }

        @Test
        @DisplayName("관람일 9일~7일 전까지 → 90% 환불")
        void sevenToNineDaysBefore_ninetyPercent() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(8));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(9_000L);
            assertThat(order.getPaidAmount()).isEqualTo(1_000L);
        }

        @Test
        @DisplayName("관람일 6일~3일 전까지 → 80% 환불")
        void threeToSixDaysBefore_eightyPercent() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(5));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(8_000L);
            assertThat(order.getPaidAmount()).isEqualTo(2_000L);
        }

        @Test
        @DisplayName("관람일 2일~1일 전까지 → 70% 환불")
        void oneToTwoDaysBefore_seventyPercent() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(2));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(7_000L);
            assertThat(order.getPaidAmount()).isEqualTo(3_000L);
        }

        @Test
        @DisplayName("관람일 당일(시작 전) → 취소 불가")
        void sameDayBeforeStart_notCancellable() {
            // 오늘의 마지막 순간을 enableDate로 잡아 자정 근처에 실행돼도 항상 같은 달력 날짜("당일")가 되게 한다.
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime endOfToday = now.toLocalDate().plusDays(1).atStartOfDay().minusNanos(1);
            Order order = buildOrder(10_000L,
                    now.minusDays(30),
                    endOfToday);

            assertThatThrownBy(() -> order.assertCancellableAt(now))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("관람일 당일에는 취소할 수 없습니다");
        }

        @Test
        @DisplayName("관람일 1일 전 → 취소 가능")
        void oneDayBefore_cancellable() {
            LocalDateTime now = LocalDateTime.now();
            Order order = buildOrder(10_000L, now.minusDays(30), now.plusDays(1));

            assertThatCode(() -> order.assertCancellableAt(now)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("공연 시작 이후 → 환불 없음(0%)")
        void afterPerformanceStarted_noRefund() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().minusHours(1));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isZero();
            assertThat(order.getPaidAmount()).isEqualTo(10_000L);
        }
    }

    @Nested
    @DisplayName("환불액의 원 미만은 올림한다")
    class RefundRoundsUp {

        private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 6, 1, 12, 0);

        private Order orderWithDaysLeft(long paidAmount, int daysUntilPerformance) {
            return buildOrder(paidAmount, AS_OF.minusDays(30), AS_OF.plusDays(daysUntilPerformance));
        }

        @ParameterizedTest(name = "결제액 {0}원, 관람일 {1}일 전 → {2}원")
        @CsvSource({
                "10001, 8, 9001", // 9,000.9
                "10009, 8, 9009", // 9,008.1 — 반올림이면 9,008
                "10001, 5, 8001", // 8,000.8
                "10004, 5, 8004", // 8,003.2 — 반올림이면 8,003
                "10001, 2, 7001", // 7,000.7
                "10003, 2, 7003"  // 7,002.1 — 반올림이면 7,002
        })
        @DisplayName("90·80·70% 구간에서 나누어떨어지지 않으면 올림한다")
        void indivisibleAmount_roundsUp(long paidAmount, int daysLeft, long expectedRefund) {
            assertThat(orderWithDaysLeft(paidAmount, daysLeft).calculateRefundAmount(AS_OF))
                    .isEqualTo(expectedRefund);
        }

        @ParameterizedTest(name = "결제액 {0}원, 관람일 {1}일 전 → {2}원")
        @CsvSource({
                "10010, 8, 9009",
                "10010, 5, 8008",
                "10010, 2, 7007",
                "0, 8, 0",
                "0, 5, 0",
                "0, 2, 0"
        })
        @DisplayName("나누어떨어지는 금액과 0원은 1원도 더해지지 않는다")
        void divisibleOrZeroAmount_unchanged(long paidAmount, int daysLeft, long expectedRefund) {
            assertThat(orderWithDaysLeft(paidAmount, daysLeft).calculateRefundAmount(AS_OF))
                    .isEqualTo(expectedRefund);
        }

        @Test
        @DisplayName("100% 구간과 유예시간 전액 환불은 결제액 그대로다")
        void fullRefund_equalsPaidAmount() {
            Order fullTier = orderWithDaysLeft(10_001L, 10);
            Order gracePeriod = buildOrder(10_001L, AS_OF.minusHours(1), AS_OF.plusDays(5));

            assertThat(fullTier.calculateRefundAmount(AS_OF)).isEqualTo(10_001L);
            assertThat(gracePeriod.calculateRefundAmount(AS_OF)).isEqualTo(10_001L);
        }

        @Test
        @DisplayName("공연 시작 이후(0%)에는 올림으로 1원이 생기지 않는다")
        void afterPerformanceStarted_staysZero() {
            Order order = buildOrder(10_001L, AS_OF.minusDays(30), AS_OF.minusHours(1));

            assertThat(order.calculateRefundAmount(AS_OF)).isZero();
        }

        @Test
        @DisplayName("결제액이 1원이어도 환불액이 결제액을 넘지 않아 취소 후 결제액이 음수가 되지 않는다")
        void smallestAmount_neverExceedsPaidAmount() {
            Order order = orderWithDaysLeft(1L, 2);

            order.cancelOrder(AS_OF, order.calculateRefundAmount(AS_OF));

            assertThat(order.getCancelAmount()).isEqualTo(1L);
            assertThat(order.getPaidAmount()).isZero();
        }
    }

    @Nested
    @DisplayName("예매 후 24시간 이내 취소 예외 — 관람일 3일 전까지에 한해 전액 환불")
    class EarlyCancelGracePeriod {

        @Test
        @DisplayName("구매 직후 취소 + 관람일 5일 전 → 80% 대신 전액 환불")
        void withinGracePeriod_overridesLowerTier() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusHours(1),
                    LocalDateTime.now().plusDays(5));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            assertThat(order.getPaidAmount()).isZero();
        }

        @Test
        @DisplayName("구매 직후 취소 + 관람일 정확히 3일 전 → 전액 환불(경계값)")
        void withinGracePeriod_exactlyThreeDaysBefore_fullRefund() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusHours(1),
                    LocalDateTime.now().plusDays(3));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            assertThat(order.getPaidAmount()).isZero();
        }

        @Test
        @DisplayName("구매 직후 취소지만 관람일 2일 전 → 예외 미적용, 일수 기준(70%) 그대로")
        void withinGracePeriod_butLessThanThreeDaysBefore_fallsBackToTier() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusHours(1),
                    LocalDateTime.now().plusDays(2));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(7_000L);
            assertThat(order.getPaidAmount()).isEqualTo(3_000L);
        }

        @Test
        @DisplayName("구매 25시간 후 취소 + 관람일 5일 전 → 24시간 초과라 예외 미적용, 일수 기준(80%) 그대로")
        void purchasedOver24HoursAgo_fallsBackToTier() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusHours(25),
                    LocalDateTime.now().plusDays(5));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isEqualTo(8_000L);
            assertThat(order.getPaidAmount()).isEqualTo(2_000L);
        }
    }

    @Nested
    @DisplayName("무료 공연(paidAmount=0) — 환불 비율과 무관하게 항상 0원 환불")
    class FreePerformance {

        @Test
        @DisplayName("전액 환불 구간이어도 결제 금액이 0원이면 환불액도 0원")
        void zeroPaidAmount_alwaysZeroRefund() {
            Order order = buildOrder(0L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(10));

            cancelAtPolicyRate(order);

            assertThat(order.getCancelAmount()).isZero();
            assertThat(order.getPaidAmount()).isZero();
        }
    }

    @Nested
    @DisplayName("failPaymentWithFullRefund — 결제대기(PENDING)가 FAIL로 귀결될 때는 일수 비율과 무관하게 항상 전액 환불(FAIL로 귀결되는 경로는 이 메서드 하나뿐)")
    class AdminLevelFail {

        @Test
        @DisplayName("관람일이 임박했어도(당일) 전액 환불로 기록한다")
        void failPaymentWithFullRefund_alwaysFullRefund() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusHours(1));

            order.failPaymentWithFullRefund();

            assertThat(order.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            assertThat(order.getPaidAmount()).isZero();
        }

        @Test
        @DisplayName("enableDate가 없는(ticketDate 미연결) 주문도 관람일 판단 없이 전액 환불로 기록한다")
        void failPaymentWithFullRefund_noEnableDate_stillFullRefund() {
            Order order = buildOrder(10_000L, LocalDateTime.now().minusDays(1), null);

            order.failPaymentWithFullRefund();

            assertThat(order.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            assertThat(order.getPaidAmount()).isZero();
        }
    }

    @Nested
    @DisplayName("calculateRefundAmount(asOf) — cancelOrder(LocalDateTime, long) 실행 전(cancelAt=null)에도 예상 환불액을 미리 계산할 수 있다")
    class PreviewRefundAmount {

        @Test
        @DisplayName("취소 확정 전(cancelAt=null)에 now 기준으로 미리 계산해도 실제 cancelOrder(LocalDateTime, long) 결과와 같다")
        void previewMatchesActualCancelOrderResult() {
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(5));

            long preview = order.calculateRefundAmount(LocalDateTime.now());
            assertThat(order.getCancelAt()).isNull(); // 미리보기 호출은 상태를 바꾸지 않는다

            cancelAtPolicyRate(order);

            assertThat(preview).isEqualTo(8_000L);
            assertThat(order.getCancelAmount()).isEqualTo(preview);
        }
    }

    @Nested
    @DisplayName("cancelOrder(cancelledAt, actualRefundAmount) — PortOne이 실제로 확정한 금액을 그대로 반영(웹훅 검증 경로)")
    class CancelWithExternallyVerifiedAmount {

        @Test
        @DisplayName("정책상 기대 환불액과 실제 전달된 금액이 다르더라도 전달된 금액을 그대로 기록한다")
        void usesGivenAmount_evenIfDifferentFromPolicyExpectation() {
            // 관람일 5일 전이면 정책상 80%(8_000원)이지만, PortOne이 실제로는 9_000원을 취소 처리했다고 가정
            Order order = buildOrder(10_000L,
                    LocalDateTime.now().minusDays(30),
                    LocalDateTime.now().plusDays(5));
            LocalDateTime cancelledAt = LocalDateTime.now();

            order.cancelOrder(cancelledAt, 9_000L);

            assertThat(order.getCancelAt()).isEqualTo(cancelledAt);
            assertThat(order.getCancelAmount()).isEqualTo(9_000L);
            assertThat(order.getPaidAmount()).isEqualTo(1_000L);
        }
    }

    @Nested
    @DisplayName("markTicketReceived — 현장 티켓 수령 체크, 기본값 false에서 한 번만 true로 바뀐다")
    class MarkTicketReceived {

        private Order buildReceivableOrder(LocalDateTime enableDate, TicketOrderStatus status) {
            Order order = new Order();
            ReflectionTestUtils.setField(order, "enableDate", enableDate);
            ReflectionTestUtils.setField(order, "ticketOrderStatus", status);
            ReflectionTestUtils.setField(order, "ticketReceived", false);
            return order;
        }

        @Test
        @DisplayName("실공연 당일 + SUCCESS 주문 → 수령 처리 성공")
        void sameDayAsPerformance_success() {
            LocalDateTime now = LocalDateTime.now();
            Order order = buildReceivableOrder(now, TicketOrderStatus.SUCCESS);

            order.markTicketReceived(now);

            assertThat(order.getTicketReceived()).isTrue();
        }

        @Test
        @DisplayName("이미 true인 주문을 다시 수령 처리하면 예외 — 한 번 true가 되면 되돌릴 수 없다")
        void alreadyReceived_throws() {
            LocalDateTime now = LocalDateTime.now();
            Order order = buildReceivableOrder(now, TicketOrderStatus.SUCCESS);
            ReflectionTestUtils.setField(order, "ticketReceived", true);

            assertThatThrownBy(() -> order.markTicketReceived(now))
                    .isInstanceOf(TicketException.class);
        }

        @ParameterizedTest
        @EnumSource(value = TicketOrderStatus.class, names = "SUCCESS", mode = EnumSource.Mode.EXCLUDE)
        @DisplayName("SUCCESS가 아닌 주문(PENDING/FAIL/CANCEL)은 수령 처리할 수 없다")
        void nonSuccessOrder_throws(TicketOrderStatus status) {
            LocalDateTime now = LocalDateTime.now();
            Order order = buildReceivableOrder(now, status);

            assertThatThrownBy(() -> order.markTicketReceived(now))
                    .isInstanceOf(TicketException.class);

            assertThat(order.getTicketReceived()).isFalse();
        }

        @Test
        @DisplayName("실공연 날짜가 아니면(예: 하루 전) 수령 처리할 수 없다")
        void notPerformanceDay_throws() {
            LocalDateTime performanceDay = LocalDateTime.now().plusDays(1);
            Order order = buildReceivableOrder(performanceDay, TicketOrderStatus.SUCCESS);

            assertThatThrownBy(() -> order.markTicketReceived(LocalDateTime.now()))
                    .isInstanceOf(TicketException.class);

            assertThat(order.getTicketReceived()).isFalse();
        }

        @Test
        @DisplayName("enableDate가 없는(ticketDate 미연결) 주문은 실공연 날짜를 판단할 수 없어 거부된다")
        void noEnableDate_throws() {
            Order order = buildReceivableOrder(null, TicketOrderStatus.SUCCESS);

            assertThatThrownBy(() -> order.markTicketReceived(LocalDateTime.now()))
                    .isInstanceOf(TicketException.class);
        }
    }

    @Nested
    @DisplayName("getOriginalPaidAmount / estimateDiscountAmount — 관리자 주문 상세 조회용 역산")
    class DiscountEstimation {

        @Test
        @DisplayName("getOriginalPaidAmount — 취소 전에는 paidAmount 그대로")
        void getOriginalPaidAmount_beforeCancel_equalsPaidAmount() {
            Order order = buildDiscountedOrder(8_000L, 0L, DiscountType.PERCENT, "20");

            assertThat(order.getOriginalPaidAmount()).isEqualTo(8_000L);
        }

        @Test
        @DisplayName("getOriginalPaidAmount — 취소 후에도 paidAmount+cancelAmount 합으로 원래 결제확정금액을 복원한다")
        void getOriginalPaidAmount_afterCancel_sumIsPreserved() {
            // 8,000원 중 6,000원만 남고 2,000원이 환불된 상태
            Order order = buildDiscountedOrder(6_000L, 2_000L, DiscountType.PERCENT, "20");

            assertThat(order.getOriginalPaidAmount()).isEqualTo(8_000L);
        }

        @Test
        @DisplayName("할인 미적용 주문(appliedDiscountType=null) → 할인금은 0")
        void noDiscount_estimatesZero() {
            Order order = buildDiscountedOrder(10_000L, 0L, null, null);

            assertThat(order.estimateDiscountAmount()).isZero();
        }

        @Test
        @DisplayName("FIXED 할인 — 저장된 할인값을 그대로 반환한다")
        void fixedDiscount_returnsStoredValue() {
            Order order = buildDiscountedOrder(7_000L, 0L, DiscountType.FIXED, "3000");

            assertThat(order.estimateDiscountAmount()).isEqualTo(3_000L);
        }

        @Test
        @DisplayName("FIXED 할인 — 취소로 paidAmount가 줄어도 원래 저장된 할인값은 그대로다")
        void fixedDiscount_unaffectedByCancellation() {
            Order order = buildDiscountedOrder(0L, 7_000L, DiscountType.FIXED, "3000");

            assertThat(order.estimateDiscountAmount()).isEqualTo(3_000L);
        }

        @Test
        @DisplayName("PERCENT 20% 할인 — 원가 10,000원에서 20% 할인된 8,000원을 역산해 2,000원을 반환한다")
        void percentDiscount_estimatesOriginalAndDerivesDiscountAmount() {
            Order order = buildDiscountedOrder(8_000L, 0L, DiscountType.PERCENT, "20");

            assertThat(order.estimateDiscountAmount()).isEqualTo(2_000L);
        }

        @Test
        @DisplayName("PERCENT 할인 — 취소 후(paidAmount+cancelAmount 기준)에도 동일하게 역산된다")
        void percentDiscount_sameEstimateAfterCancellation() {
            Order order = buildDiscountedOrder(3_000L, 5_000L, DiscountType.PERCENT, "20");

            assertThat(order.estimateDiscountAmount()).isEqualTo(2_000L);
        }

        @ParameterizedTest(name = "결제액 {0}원, {1}% 할인 → 할인액 {2}원")
        @CsvSource({
                "10001, 30, 4287", // 원가 14,287.14 → 14,288 (반올림이면 14,287이라 재적용 시 10,000원이 된다)
                "9001, 10, 1001",  // 원가 10,001.11 → 10,002
                "3334, 33, 1643",  // 원가 4,976.12 → 4,977
                "10000, 30, 4286", // 원가 14,285.71 → 14,286
                "1, 10, 1"         // 원가 1.11 → 2
        })
        @DisplayName("PERCENT 할인 — 나누어떨어지지 않으면 원가를 올림해, 할인을 다시 적용(원 미만 내림)하면 원래 결제액이 나온다")
        void percentDiscount_indivisible_roundTripsToPaidAmount(long paidAmount, long percent, long expectedDiscount) {
            Order order = buildDiscountedOrder(paidAmount, 0L, DiscountType.PERCENT, String.valueOf(percent));

            long discountAmount = order.estimateDiscountAmount();

            assertThat(discountAmount).isEqualTo(expectedDiscount);
            long estimatedOriginalAmount = paidAmount + discountAmount;
            assertThat(estimatedOriginalAmount * (100 - percent) / 100).isEqualTo(paidAmount);
        }

        @Test
        @DisplayName("PERCENT 100% 할인 — 원가를 역산할 기준값 자체가 0이라 추정 불가, 0을 반환한다")
        void percentFullDiscount_cannotEstimate_returnsZero() {
            Order order = buildDiscountedOrder(0L, 0L, DiscountType.PERCENT, "100");

            assertThat(order.estimateDiscountAmount()).isZero();
        }
    }

    @Nested
    @DisplayName("recordDiscountAmount / resolveDiscountAmount — 주문 생성 시점에 정확히 기록된 할인액")
    class DiscountAmountRecording {

        @Test
        @DisplayName("기록된 값이 있으면 그 값을 그대로 반환한다 — appliedDiscountType이 있어도 역산하지 않는다")
        void recordedValue_takesPrecedenceOverEstimate() {
            Order order = buildDiscountedOrder(8_000L, 0L, DiscountType.PERCENT, "20"); // 역산하면 2_000
            order.recordDiscountAmount(1_234L); // 실제 기록된 값은 역산값과 달라도 그대로 사용된다

            assertThat(order.resolveDiscountAmount()).isEqualTo(1_234L);
        }

        @Test
        @DisplayName("기록된 값이 0이어도(할인 없음을 명시) 역산을 타지 않고 0을 그대로 반환한다")
        void recordedZero_notTreatedAsMissing() {
            Order order = buildDiscountedOrder(10_000L, 0L, DiscountType.PERCENT, "20");
            order.recordDiscountAmount(0L);

            assertThat(order.resolveDiscountAmount()).isZero();
        }

        @Test
        @DisplayName("기록된 값이 없으면(컬럼 도입 이전 과거 주문) estimateDiscountAmount()로 대체한다")
        void missingValue_fallsBackToEstimate() {
            Order order = buildDiscountedOrder(8_000L, 0L, DiscountType.PERCENT, "20"); // record 호출 안 함

            assertThat(order.resolveDiscountAmount()).isEqualTo(order.estimateDiscountAmount())
                    .isEqualTo(2_000L);
        }
    }
}
