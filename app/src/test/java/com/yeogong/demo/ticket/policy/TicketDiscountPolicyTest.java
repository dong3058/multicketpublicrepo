package com.yeogong.demo.ticket.policy;

import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.policy.TicketDiscountPolicy.TicketLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TicketDiscountPolicy — 주문 줄별 할인 금액")
class TicketDiscountPolicyTest {

    @Test
    @DisplayName("줄마다 자기 할인 하나만 적용되고, 할인이 없는 줄은 0이다(입력 순서 유지)")
    void eachLineGetsOnlyItsOwnDiscount() {
        List<Long> amounts = TicketDiscountPolicy.discountAmounts(List.of(
                new TicketLine(10_000L, 1L, percent("10")),
                new TicketLine(10_000L, 1L, null),
                new TicketLine(10_000L, 1L, percent("50")),
                new TicketLine(10_000L, 2L, fixed("3000"))));

        assertThat(amounts).containsExactly(1_000L, 0L, 5_000L, 6_000L);
    }

    @Test
    @DisplayName("PERCENT — 같은 할인을 쓴 줄은 소계 합에 한 번만 내림해, 줄을 나눠도 합쳐도 할인 합계가 같다")
    void percent_roundsOncePerDiscount() {
        Discount discount = percent("50");

        List<Long> merged = TicketDiscountPolicy.discountAmounts(List.of(new TicketLine(1_001L, 3L, discount)));
        List<Long> split = TicketDiscountPolicy.discountAmounts(List.of(
                new TicketLine(1_001L, 1L, discount),
                new TicketLine(1_001L, 1L, discount),
                new TicketLine(1_001L, 1L, discount)));

        // 결제액 3,003 × 50% = 1,501.5 → 1,501, 할인 1,502. 줄마다 내림하면 결제액 500 × 3이라 할인이 1,503이 된다.
        assertThat(merged).containsExactly(1_502L);
        assertThat(split).containsExactly(501L, 500L, 501L);
    }

    @Test
    @DisplayName("PERCENT — 사이에 다른 할인 줄이 끼어도 같은 할인끼리만 합쳐 내림한다")
    void percent_accumulatesPerDiscount() {
        Discount half = percent("50");

        List<Long> amounts = TicketDiscountPolicy.discountAmounts(List.of(
                new TicketLine(1_001L, 1L, half),
                new TicketLine(1_001L, 1L, percent("50")),
                new TicketLine(1_001L, 1L, half)));

        assertThat(amounts).containsExactly(501L, 501L, 500L);
    }

    @Test
    @DisplayName("PERCENT 경계 — 0%는 0, 100%는 소계 전액")
    void percent_boundaries() {
        assertThat(TicketDiscountPolicy.discountAmounts(List.of(
                new TicketLine(9_999L, 2L, percent("0")),
                new TicketLine(9_999L, 2L, percent("100"))))).containsExactly(0L, 19_998L);
    }

    @Test
    @DisplayName("FIXED가 단가를 넘으면 단가까지만 깎고, 남는 할인액이 같은 할인의 다른 줄로 넘어가지 않는다")
    void fixed_cappedAtUnitPriceWithoutCarryOver() {
        Discount discount = fixed("7000");

        List<Long> amounts = TicketDiscountPolicy.discountAmounts(List.of(
                new TicketLine(5_000L, 2L, discount),
                new TicketLine(20_000L, 1L, discount)));

        assertThat(amounts).containsExactly(10_000L, 7_000L);
    }

    private static Discount percent(String value) {
        return Discount.builder().discountType(DiscountType.PERCENT).discountValue(value).build();
    }

    private static Discount fixed(String value) {
        return Discount.builder().discountType(DiscountType.FIXED).discountValue(value).build();
    }
}
