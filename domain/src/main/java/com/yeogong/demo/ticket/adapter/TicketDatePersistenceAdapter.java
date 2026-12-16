package com.yeogong.demo.ticket.adapter;

import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.ticket.repository.TicketDateJdbcRepository;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link TicketDatePort}의 JPA/QueryDSL 구현 — {@link TicketDateRepository}, {@link TicketDateJdbcRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class TicketDatePersistenceAdapter implements TicketDatePort {

    private final TicketDateRepository ticketDateRepository;
    private final TicketDateJdbcRepository ticketDateJdbcRepository;

    @Override
    public int decreaseAmountLeft(Long id, long qty) {
        return ticketDateRepository.decreaseAmountLeft(id, qty);
    }

    @Override
    public Optional<TicketDate> findWithPerformanceById(Long id) {
        return ticketDateRepository.findWithPerformanceById(id);
    }

    @Override
    public void deleteByPerformanceId(Long performanceId) {
        ticketDateRepository.deleteByPerformanceId(performanceId);
    }

    @Override
    public Optional<TicketDate> findById(Long id) {
        return ticketDateRepository.findById(id);
    }

    @Override
    public Optional<TicketDate> findByIdAndPerformanceId(Long id, Long performanceId) {
        return ticketDateRepository.findByIdAndPerformanceId(id, performanceId);
    }

    @Override
    public List<TicketDate> findByPerformanceIdAndDeletedFalseOrderByEnableDateDesc(Long performanceId) {
        return ticketDateRepository.findByPerformanceIdAndDeletedFalseOrderByEnableDateDesc(performanceId);
    }

    @Override
    public List<TicketDate> findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(Long seasonId) {
        return ticketDateRepository.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(seasonId);
    }

    @Override
    public Optional<LocalDateTime> findLastBookableEnableDateByCreatorId(Long creatorId, LocalDateTime now) {
        return ticketDateRepository.findLastBookableEnableDateByCreatorId(creatorId, now);
    }

    @Override
    public Optional<LocalDateTime> findMaxUpcomingEnableDate(Long id, LocalDateTime from) {
        return ticketDateRepository.findMaxUpcomingEnableDate(id, from);
    }

    @Override
    public int increaseAmountLeft(Long id, long qty) {
        return ticketDateRepository.increaseAmountLeft(id, qty);
    }

    @Override
    public void softDeleteAllByPerformanceId(Long performanceId) {
        ticketDateRepository.softDeleteAllByPerformanceId(performanceId);
    }

    @Override
    public void bulkInsert(Long performanceId, Long seasonId, List<LocalDateTime> enableDates, Long amount) {
        ticketDateJdbcRepository.bulkInsert(performanceId, seasonId, enableDates, amount);
    }

    @Override
    public TicketDate save(TicketDate entity) {
        return ticketDateRepository.save(entity);
    }

    @Override
    public void delete(TicketDate entity) {
        ticketDateRepository.delete(entity);
    }

    @Override
    public int markSettled(Collection<Long> ids, LocalDateTime settledAt) {
        return ticketDateRepository.markSettled(ids, settledAt);
    }
}
