package com.yeogong.demo.ticket.policy;

import com.yeogong.demo.ticket.DiscountType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 주문 단위로 보여 줄 할인명을 구매 로그의 할인 스냅샷에서 조립한다 — 주문 조회 응답과 예매 안내 메일은 {@link #join},
 * 창작자용 예매자 리스트와 예매 내역 CSV는 할인별 수량까지 보여 주는 {@link #joinWithCount}를 쓴다.
 */
public final class AppliedDiscountNames {

    /** 구매 로그 한 행의 할인 스냅샷. 할인 미적용 행은 모두 null이다. */
    public record AppliedDiscount(DiscountType type, String value, String name) {
    }

    /** 구매 로그 한 행의 할인과 그 할인이 적용된 매수. */
    public record DiscountedTickets(AppliedDiscount discount, long count) {
    }

    private AppliedDiscountNames() {
    }

    /**
     * 처음 나온 순서대로 ", "로 이어 붙이고, 이름이 하나도 없으면 null을 돌려준다. 같은 할인을 여러 행에 쓴 주문은 한 번만
     * 보여 주되, 이름만 같고 종류·값이 다른 할인은 서로 다른 할인이라 따로 남긴다.
     */
    public static String join(Stream<AppliedDiscount> discounts) {
        String names = discounts
                .distinct()
                .map(AppliedDiscount::name)
                .filter(Objects::nonNull)
                .collect(Collectors.joining(", "));
        return names.isEmpty() ? null : names;
    }

    /**
     * "국가유공자2 / 학생1"처럼 할인명 뒤에 매수를 붙여 처음 나온 순서대로 잇고, 할인이 없으면 null을 돌려준다.
     * 같은 할인인지는 {@link #join}과 같은 기준(종류·값·이름)으로 보고 매수를 합친다.
     */
    public static String joinWithCount(Stream<DiscountedTickets> tickets) {
        Map<AppliedDiscount, Long> countByDiscount = tickets
                .filter(t -> t.discount().name() != null)
                .collect(Collectors.groupingBy(DiscountedTickets::discount, LinkedHashMap::new,
                        Collectors.summingLong(DiscountedTickets::count)));
        if (countByDiscount.isEmpty()) {
            return null;
        }
        return countByDiscount.entrySet().stream()
                .map(e -> e.getKey().name() + e.getValue())
                .collect(Collectors.joining(" / "));
    }
}
