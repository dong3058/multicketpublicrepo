package com.yeogong.demo.ticket.policy;

import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.policy.AppliedDiscountNames.AppliedDiscount;
import com.yeogong.demo.ticket.policy.AppliedDiscountNames.DiscountedTickets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AppliedDiscountNames — 구매 로그에서 주문 단위 할인명 조립")
class AppliedDiscountNamesTest {

    private static final AppliedDiscount STUDENT = new AppliedDiscount(DiscountType.PERCENT, "10", "학생");
    private static final AppliedDiscount EARLY = new AppliedDiscount(DiscountType.FIXED, "3000", "조기 예매");
    private static final AppliedDiscount NONE = new AppliedDiscount(null, null, null);

    @Test
    @DisplayName("입력(구매 로그 id) 순서대로 이어 붙인다")
    void keepsInputOrder() {
        assertThat(AppliedDiscountNames.join(Stream.of(STUDENT, EARLY))).isEqualTo("학생, 조기 예매");
        assertThat(AppliedDiscountNames.join(Stream.of(EARLY, STUDENT))).isEqualTo("조기 예매, 학생");
    }

    @Test
    @DisplayName("종류·값·이름이 모두 같은 할인은 떨어져 있어도 처음 나온 자리에 한 번만 넣는다")
    void sameDiscount_onlyOnceAtFirstPosition() {
        AppliedDiscount sameStudent = new AppliedDiscount(DiscountType.PERCENT, "10", "학생");

        assertThat(AppliedDiscountNames.join(Stream.of(STUDENT, EARLY, sameStudent))).isEqualTo("학생, 조기 예매");
    }

    @Test
    @DisplayName("이름이 같아도 값이나 종류가 다르면 서로 다른 할인이라 각각 넣는다")
    void sameNameDifferentValueOrType_keptSeparately() {
        AppliedDiscount otherValue = new AppliedDiscount(DiscountType.PERCENT, "20", "학생");
        AppliedDiscount otherType = new AppliedDiscount(DiscountType.FIXED, "10", "학생");

        assertThat(AppliedDiscountNames.join(Stream.of(STUDENT, otherValue))).isEqualTo("학생, 학생");
        assertThat(AppliedDiscountNames.join(Stream.of(STUDENT, otherType))).isEqualTo("학생, 학생");
    }

    @Test
    @DisplayName("할인 미적용 행이나 이름 없는 할인은 건너뛰고 구분자도 남기지 않는다")
    void namelessRows_skipped() {
        AppliedDiscount nameless = new AppliedDiscount(DiscountType.PERCENT, "5", null);

        assertThat(AppliedDiscountNames.join(Stream.of(NONE, STUDENT, nameless, EARLY, NONE)))
                .isEqualTo("학생, 조기 예매");
    }

    @Test
    @DisplayName("전부 할인 미적용이면 빈 문자열이 아니라 null이다")
    void allRowsWithoutDiscount_null() {
        assertThat(AppliedDiscountNames.join(Stream.of(NONE, NONE))).isNull();
    }

    @Test
    @DisplayName("할인은 있지만 이름이 하나도 없거나 행이 없으면 null이다")
    void noNames_null() {
        assertThat(AppliedDiscountNames.join(Stream.of(
                new AppliedDiscount(DiscountType.PERCENT, "10", null),
                new AppliedDiscount(DiscountType.FIXED, "3000", null)))).isNull();
        assertThat(AppliedDiscountNames.join(Stream.empty())).isNull();
    }

    @Nested
    @DisplayName("joinWithCount — 할인별 수량까지 조립")
    class JoinWithCount {

        @Test
        @DisplayName("할인명 뒤에 매수를 붙여 입력 순서대로 \" / \"로 잇는다")
        void appendsCountInInputOrder() {
            assertThat(AppliedDiscountNames.joinWithCount(Stream.of(tickets(STUDENT, 2), tickets(EARLY, 1))))
                    .isEqualTo("학생2 / 조기 예매1");
            assertThat(AppliedDiscountNames.joinWithCount(Stream.of(tickets(EARLY, 1), tickets(STUDENT, 2))))
                    .isEqualTo("조기 예매1 / 학생2");
        }

        @Test
        @DisplayName("같은 할인이 여러 행이면 처음 나온 자리에 매수를 합쳐 한 번만 넣는다")
        void sameDiscount_countsSummedAtFirstPosition() {
            AppliedDiscount sameStudent = new AppliedDiscount(DiscountType.PERCENT, "10", "학생");

            assertThat(AppliedDiscountNames.joinWithCount(
                    Stream.of(tickets(STUDENT, 1), tickets(EARLY, 1), tickets(sameStudent, 2))))
                    .isEqualTo("학생3 / 조기 예매1");
        }

        @Test
        @DisplayName("이름이 같아도 값이나 종류가 다르면 매수를 합치지 않는다")
        void sameNameDifferentValueOrType_notSummed() {
            AppliedDiscount otherValue = new AppliedDiscount(DiscountType.PERCENT, "20", "학생");
            AppliedDiscount otherType = new AppliedDiscount(DiscountType.FIXED, "10", "학생");

            assertThat(AppliedDiscountNames.joinWithCount(
                    Stream.of(tickets(STUDENT, 1), tickets(otherValue, 2), tickets(otherType, 3))))
                    .isEqualTo("학생1 / 학생2 / 학생3");
        }

        @Test
        @DisplayName("할인 미적용 행은 건너뛰고, 남는 할인이 없거나 행이 없으면 null이다")
        void rowsWithoutDiscount_skippedOrNull() {
            assertThat(AppliedDiscountNames.joinWithCount(Stream.of(tickets(NONE, 3), tickets(STUDENT, 1))))
                    .isEqualTo("학생1");
            assertThat(AppliedDiscountNames.joinWithCount(Stream.of(tickets(NONE, 3)))).isNull();
            assertThat(AppliedDiscountNames.joinWithCount(Stream.empty())).isNull();
        }

        private DiscountedTickets tickets(AppliedDiscount discount, long count) {
            return new DiscountedTickets(discount, count);
        }
    }
}
