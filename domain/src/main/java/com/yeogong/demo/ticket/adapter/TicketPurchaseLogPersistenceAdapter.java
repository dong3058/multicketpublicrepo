package com.yeogong.demo.ticket.adapter;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.ticket.repository.TicketPurChaseLogRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link TicketPurchaseLogPort}의 JPA/QueryDSL 구현 — {@link TicketPurChaseLogRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class TicketPurchaseLogPersistenceAdapter implements TicketPurchaseLogPort {

    private final TicketPurChaseLogRepository ticketPurChaseLogRepository;

    @Override
    public List<TicketPurChaseLog> findByOrder_OrderId(Long orderId) {
        return ticketPurChaseLogRepository.findByOrder_OrderId(orderId);
    }

    @Override
    public List<TicketPurChaseLog> findByOrder_OrderIdOrderByIdAsc(Long orderId) {
        return ticketPurChaseLogRepository.findByOrder_OrderIdOrderByIdAsc(orderId);
    }

    @Override
    public TicketPurChaseLog save(TicketPurChaseLog entity) {
        return ticketPurChaseLogRepository.save(entity);
    }

    @Override
    public long sumCountByMemberAndTicketDateAndStatusIn(Long memberId, Long ticketDateId, List<TicketOrderStatus> statuses) {
        return ticketPurChaseLogRepository.sumCountByMemberAndTicketDateAndStatusIn(memberId, ticketDateId, statuses);
    }
}
