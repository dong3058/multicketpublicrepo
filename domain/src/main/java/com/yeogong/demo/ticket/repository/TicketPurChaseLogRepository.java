package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TicketPurChaseLogRepository extends JpaRepository<TicketPurChaseLog, Long> {

    List<TicketPurChaseLog> findByOrder_OrderId(Long orderId);

    /**
     * {@code id}(PK) 오름차순 — {@code ORDER BY} 없는 {@link #findByOrder_OrderId}는 행 순서를
     * 보장하지 않아, 같은 주문을 여러 번 조회했을 때(KOPIS 송신의 예매/취소 추출처럼 서로 다른
     * 날짜에 각각 호출되는 경우) 순서가 달라질 수 있다 — {@code updateCount}로 행이 UPDATE되면
     * (재고 복원) Postgres MVCC상 물리적 저장 위치가 바뀌어 순서가 흔들릴 여지가 있기 때문이다.
     * {@code id}는 생성 이후 절대 바뀌지 않으므로 이 메서드만 호출마다 안정적인 순서를 보장한다 —
     * KOPIS ticketInnb 채번처럼 "예매 때와 취소 때 같은 순서로 쪼개야 하는" 용도에 쓴다
     * ({@code KopisTicketExtractionService.buildItems} 참고).
     */
    List<TicketPurChaseLog> findByOrder_OrderIdOrderByIdAsc(Long orderId);

    Optional<TicketPurChaseLog> findByOrder_OrderIdAndTicketType(Long orderId, TicketType ticketType);

    /**
     * 회원이 특정 회차에 대해 주어진 상태(PENDING/SUCCESS)의 주문으로 예매한 누적 매수. 부분 취소된 주문은
     * 로그 count가 이미 줄어 있어 남은 매수만 합산된다. 해당 주문이 없으면 0.
     */
    @Query("""
        SELECT COALESCE(SUM(l.count), 0L) FROM TicketPurChaseLog l
        WHERE l.order.member.id = :memberId
          AND l.order.ticketDate.id = :ticketDateId
          AND l.order.ticketOrderStatus IN :statuses
        """)
    long sumCountByMemberAndTicketDateAndStatusIn(@Param("memberId") Long memberId,
                                                   @Param("ticketDateId") Long ticketDateId,
                                                   @Param("statuses") List<TicketOrderStatus> statuses);
}
