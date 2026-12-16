package com.yeogong.demo.ticket.dto;

import java.time.LocalDateTime;

/**
 * 공연 상세 조회 쿼리 한 번으로 읽어 온 회차 한 줄 — 예매 마감(limitTime)은 공연 정보(L1 캐시)에 있어
 * 조회 시점에는 모르므로, 구매 불가 여부는 {@link TicketDateDto#from(TicketDateRow, Integer)}에서 계산한다.
 */
public record TicketDateRow(Long id, Long seasonId, LocalDateTime enableDate, Long amountLeft) {
}
