package com.yeogong.demo.ticket.adapter;

import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import com.yeogong.demo.ticket.repository.TicketInfoJdbcRepository;
import com.yeogong.demo.ticket.repository.TicketInfoRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link TicketInfoPort}의 JPA/QueryDSL 구현 — {@link TicketInfoRepository}, {@link TicketInfoJdbcRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class TicketInfoPersistenceAdapter implements TicketInfoPort {

    private final TicketInfoRepository ticketInfoRepository;
    private final TicketInfoJdbcRepository ticketInfoJdbcRepository;

    @Override
    public void deleteByPerformanceId(Long performanceId) {
        ticketInfoRepository.deleteByPerformanceId(performanceId);
    }

    @Override
    public List<TicketInfo> findByPerformanceId(Long performanceId) {
        return ticketInfoRepository.findByPerformanceId(performanceId);
    }

    @Override
    public List<TicketInfo> findByPerformanceIdAndDeletedFalse(Long performanceId) {
        return ticketInfoRepository.findByPerformanceIdAndDeletedFalse(performanceId);
    }

    @Override
    public List<TicketInfo> findBySeasonIdAndDeletedFalse(Long seasonId) {
        return ticketInfoRepository.findBySeasonIdAndDeletedFalse(seasonId);
    }

    @Override
    public Optional<TicketInfo> findByTicketDateIdAndTicketType(Long ticketDateId, TicketType ticketType) {
        return ticketInfoRepository.findByTicketDateIdAndTicketType(ticketDateId, ticketType);
    }

    @Override
    public Optional<TicketInfo> findById(Long id) {
        return ticketInfoRepository.findById(id);
    }

    @Override
    public TicketInfo save(TicketInfo entity) {
        return ticketInfoRepository.save(entity);
    }

    @Override
    public void delete(TicketInfo entity) {
        ticketInfoRepository.delete(entity);
    }

    @Override
    public void softDeleteAllByPerformanceId(Long performanceId) {
        ticketInfoRepository.softDeleteAllByPerformanceId(performanceId);
    }

    @Override
    public void bulkInsert(Long performanceId, Long seasonId, List<TicketInfoRequest> ticketInfos) {
        ticketInfoJdbcRepository.bulkInsert(performanceId, seasonId, ticketInfos);
    }
}
