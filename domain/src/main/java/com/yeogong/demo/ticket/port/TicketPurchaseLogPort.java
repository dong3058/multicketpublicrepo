package com.yeogong.demo.ticket.port;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import java.util.List;

/** ticket 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.ticket.adapter.TicketPurchaseLogPersistenceAdapter}가 맡는다. */
public interface TicketPurchaseLogPort {

    List<TicketPurChaseLog> findByOrder_OrderId(Long orderId);

    List<TicketPurChaseLog> findByOrder_OrderIdOrderByIdAsc(Long orderId);

    TicketPurChaseLog save(TicketPurChaseLog entity);

    long sumCountByMemberAndTicketDateAndStatusIn(Long memberId, Long ticketDateId, List<TicketOrderStatus> statuses);
}
