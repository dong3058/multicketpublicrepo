package com.yeogong.demo.kopisrest.dto;

import java.time.LocalDateTime;

/** 공연·회차(TicketDate) 단위 예매/취소 건수·금액 집계 1행 — dailysumList/monthlysumList 공통. */
public record OrderAggregateRow(
        Long performanceId,
        String performanceTitle,
        String venueName,
        Long ticketDateId,
        LocalDateTime enableDate,
        Long ntssViewingCo,
        Long canclViewingCo,
        Long ntssSmAmount,
        Long canclSmAmount
) {
}
