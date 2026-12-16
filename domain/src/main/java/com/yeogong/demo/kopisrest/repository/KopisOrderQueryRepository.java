package com.yeogong.demo.kopisrest.repository;

import com.yeogong.demo.kopisrest.dto.IdRange;
import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;

import java.time.LocalDateTime;
import java.util.List;

/** kopisrest 전송 데이터 추출용 QueryDSL 조회 — Order/TicketDate/Performance를 직접 질의한다. */
public interface KopisOrderQueryRepository {

    /**
     * [from, to) 구간에 {@code paidAt} 또는 {@code cancelAt}이 속하는 주문의 orderId MIN/MAX.
     * ticketList 추출 파티셔닝(order_id 범위 4등분) 기준이다.
     */
    IdRange getOrderIdRange(LocalDateTime from, LocalDateTime to);

    /** 전체 공연의 performance_id MIN/MAX — dailysum/monthlysum 추출 파티셔닝 기준. */
    IdRange getPerformanceIdRange();

    /**
     * [minPerformanceId, maxPerformanceId] 범위의 공연·회차 중 [from, to) 구간에 결제/취소 활동이
     * 있는 건만 집계한다.
     */
    List<OrderAggregateRow> getAggregates(Long minPerformanceId, Long maxPerformanceId,
                                           LocalDateTime from, LocalDateTime to);
}
