package com.yeogong.demo.ticket.entity;

import com.yeogong.demo.ticket.DiscountType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static com.yeogong.demo.ticket.DiscountType.FIXED;
import static com.yeogong.demo.ticket.DiscountType.PERCENT;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Discount.validate() 순수 단위 테스트.
 * 외부 의존성 없음.
 */
class DiscountValidateTest {

    @Nested
    @DisplayName("PERCENT 할인 검증")
    class PercentDiscount {

        @Test
        @DisplayName("PERCENT 0 → 정상")
        void percent_0_valid() {
            assertThatCode(() -> Discount.validate(PERCENT, "0", null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("PERCENT 100 (상한 경계값) → 정상")
        void percent_100_boundary_valid() {
            assertThatCode(() -> Discount.validate(PERCENT, "100", null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("PERCENT 101 (상한 초과) → IllegalArgumentException")
        void percent_101_throws() {
            assertThatThrownBy(() -> Discount.validate(PERCENT, "101", null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("100을 초과");
        }

        @Test
        @DisplayName("PERCENT 50 → 정상")
        void percent_50_valid() {
            assertThatCode(() -> Discount.validate(PERCENT, "50", null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("PERCENT — minTicketPrice는 무시 (PERCENT에 가격 제한 없음)")
        void percent_minPriceIgnored() {
            assertThatCode(() -> Discount.validate(PERCENT, "99", 1L)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("FIXED 할인 검증")
    class FixedDiscount {

        @Test
        @DisplayName("FIXED — minTicketPrice 이하 → 정상")
        void fixed_belowMinPrice_valid() {
            assertThatCode(() -> Discount.validate(FIXED, "9000", 10_000L)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("FIXED — minTicketPrice 동일(경계값) → 정상")
        void fixed_equalToMinPrice_boundary_valid() {
            assertThatCode(() -> Discount.validate(FIXED, "10000", 10_000L)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("FIXED — minTicketPrice 1원 초과 → IllegalArgumentException")
        void fixed_exceeds1Won_throws() {
            assertThatThrownBy(() -> Discount.validate(FIXED, "10001", 10_000L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최소 티켓 가격")
                    .hasMessageContaining("10001")
                    .hasMessageContaining("10000");
        }

        @Test
        @DisplayName("FIXED — minTicketPrice=null이면 상한 검증 없음 → 정상")
        void fixed_nullMinPrice_noUpperLimit() {
            assertThatCode(() -> Discount.validate(FIXED, "99999999", null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("FIXED 0 → 정상 (할인 없음도 허용)")
        void fixed_zero_valid() {
            assertThatCode(() -> Discount.validate(FIXED, "0", 10_000L)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("공통 입력값 검증")
    class CommonValidation {

        @Test
        @DisplayName("음수 값 → IllegalArgumentException")
        void negative_value_throws() {
            assertThatThrownBy(() -> Discount.validate(PERCENT, "-1", null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("0 이상");
        }

        @Test
        @DisplayName("숫자가 아닌 문자열 → IllegalArgumentException")
        void non_numeric_throws() {
            assertThatThrownBy(() -> Discount.validate(FIXED, "abc", null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("숫자여야 합니다");
        }

        @Test
        @DisplayName("빈 문자열 → IllegalArgumentException")
        void empty_string_throws() {
            assertThatThrownBy(() -> Discount.validate(PERCENT, "", null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
