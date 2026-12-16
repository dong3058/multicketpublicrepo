package com.yeogong.demo.performance.dto;

import com.yeogong.demo.ticket.dto.TicketDateRow;

import java.util.List;

/**
 * 공개 상세 조회에서 캐시하지 않고 매 요청 라이브로 읽는 값 — SQL 한 번으로 노출 확인과 함께 읽는다.
 * 회차(잔여 좌석)와, 로그인 회원이면 즐겨찾기 여부(비로그인이면 항상 false).
 */
public record PerformanceDetailLiveRows(List<TicketDateRow> ticketDates, boolean favorite) {
}
