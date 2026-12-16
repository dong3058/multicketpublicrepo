package com.yeogong.demo.ticket.port;

import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketInfo;
import java.util.List;
import java.util.Optional;

/** ticket 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.ticket.adapter.TicketInfoPersistenceAdapter}가 맡는다. */
public interface TicketInfoPort {

    void deleteByPerformanceId(Long performanceId);

    List<TicketInfo> findByPerformanceId(Long performanceId);

    List<TicketInfo> findByPerformanceIdAndDeletedFalse(Long performanceId);

    List<TicketInfo> findBySeasonIdAndDeletedFalse(Long seasonId);

    Optional<TicketInfo> findByTicketDateIdAndTicketType(Long ticketDateId, TicketType ticketType);

    Optional<TicketInfo> findById(Long id);

    TicketInfo save(TicketInfo entity);

    void delete(TicketInfo entity);

    void softDeleteAllByPerformanceId(Long performanceId);

    void bulkInsert(Long performanceId, Long seasonId, List<TicketInfoRequest> ticketInfos);
}
