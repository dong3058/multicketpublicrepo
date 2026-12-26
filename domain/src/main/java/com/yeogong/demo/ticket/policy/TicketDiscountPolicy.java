package com.yeogong.demo.ticket.policy;

import com.yeogong.demo.ticket.entity.Discount;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 주문 줄별 할인 금액 계산 — 티켓 한 장에는 할인을 하나만 적용하므로, 한 줄의 티켓은 모두 그 줄의 할인 하나만
 * 받는다. 할인은 티켓 종류를 가리지 않는다.
 */
public final class TicketDiscountPolicy {

    /** 주문 한 줄(단가·수량·적용할 할인). 할인 미적용이면 discount가 null이다. */
    public record TicketLine(long unitPrice, long count, Discount discount) {
        public long subtotal() {
            return unitPrice * count;
        }
    }

    private TicketDiscountPolicy() {
    }

    /**
     * 줄마다 깎이는 금액을 입력 순서대로 돌려준다.
     * <ul>
     *   <li>PERCENT: 같은 할인을 쓰는 줄들의 소계 합에 한 번만 내림한다 — 줄별로 내림하면 같은 구매라도 줄을 어떻게
     *       나눠 보내느냐에 따라 총액이 달라진다. 줄별 금액은 누적 결제액의 차로 구해 합계가 정확히 맞는다.</li>
     *   <li>FIXED: 장당 할인 값만큼 빼되 단가를 넘지 않는다 — 남는 할인액이 다른 티켓으로 넘어가지 않는다.</li>
     * </ul>
     */
    public static List<Long> discountAmounts(List<TicketLine> lines) {
        Map<Discount, Long> subtotalByDiscount = new HashMap<>();
        List<Long> amounts = new ArrayList<>(lines.size());
        for (TicketLine line : lines) {
            Discount discount = line.discount();
            if (discount == null) {
                amounts.add(0L);
                continue;
            }
            long value = Long.parseLong(discount.getDiscountValue());
            amounts.add(switch (discount.getDiscountType()) {
                case PERCENT -> {
                    long before = subtotalByDiscount.getOrDefault(discount, 0L);
                    long after = before + line.subtotal();
                    subtotalByDiscount.put(discount, after);
                    yield line.subtotal() - (percentPayable(after, value) - percentPayable(before, value));
                }
                case FIXED -> Math.min(value, line.unitPrice()) * line.count();
            });
        }
        return amounts;
    }

    private static long percentPayable(long subtotal, long percent) {
        return subtotal * (100 - percent) / 100;
    }
}
