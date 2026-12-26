package com.yeogong.demo.ticket.dto;

/**
 * 구매 서비스가 다루는 주문 한 줄 — 이 줄의 티켓 {@code count}장 모두에 할인 {@code discountId} 하나가 적용된다.
 *
 * @param discountId 할인 미적용이면 null
 */
public record TicketPurchaseLine(String ticketType, Long count, Long discountId) {
}
