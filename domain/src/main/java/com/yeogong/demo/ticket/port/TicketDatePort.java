package com.yeogong.demo.ticket.port;

import com.yeogong.demo.ticket.entity.TicketDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** ticket 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.ticket.adapter.TicketDatePersistenceAdapter}가 맡는다. */
public interface TicketDatePort {

    int decreaseAmountLeft(Long id, long qty);

    void deleteByPerformanceId(Long performanceId);

    Optional<TicketDate> findById(Long id);

    /** 회차와 그 공연을 한 번에 읽는다(예매 검증용). */
    Optional<TicketDate> findWithPerformanceById(Long id);

    Optional<TicketDate> findByIdAndPerformanceId(Long id, Long performanceId);

    List<TicketDate> findByPerformanceIdAndDeletedFalseOrderByEnableDateDesc(Long performanceId);

    List<TicketDate> findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(Long seasonId);

    Optional<LocalDateTime> findLastBookableEnableDateByCreatorId(Long creatorId, LocalDateTime now);

    Optional<LocalDateTime> findMaxUpcomingEnableDate(Long id, LocalDateTime from);

    int increaseAmountLeft(Long id, long qty);

    void softDeleteAllByPerformanceId(Long performanceId);

    void bulkInsert(Long performanceId, Long seasonId, List<LocalDateTime> enableDates, Long amount);

    TicketDate save(TicketDate entity);

    void delete(TicketDate entity);

    /** 정산을 마친 회차를 정산 완료로 표시한다 — 이미 표시된 회차는 건드리지 않고, 바뀐 row 수를 돌려준다. */
    int markSettled(Collection<Long> ids, LocalDateTime settledAt);
}
