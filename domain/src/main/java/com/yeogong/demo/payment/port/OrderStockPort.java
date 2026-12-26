package com.yeogong.demo.payment.port;

import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderMemberSnapshot;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;

import java.util.List;
import java.util.Optional;

/**
 * 회차 재고를 바꾸는 주문 쓰기를 SQL 한 문장으로 처리하는 out port.
 *
 * <p>재고 UPDATE는 회차 행에 쓰기 잠금을 걸고 커밋까지 쥔다. 같은 회차의 예매·취소는 회원이 달라도 이 잠금을 기다린다.
 * 그래서 재고와 함께 바뀌는 행(주문·회원 스냅샷·구매 로그·outbox)을 한 문장에 묶고, 호출부는 트랜잭션 없이 부른다 —
 * 문장이 끝나면 바로 자동 커밋돼, 잠금이 DB 안에서 문장이 도는 동안만 잡히고 앱과 DB 사이 왕복을 기다리지 않는다.
 * 한 문장이라 중간에 실패하면 전부 반영되지 않는다.</p>
 *
 * <p>호출부가 이미 트랜잭션 안에 있으면 그 트랜잭션에 합류한다(결과는 같고, 잠금이 그 트랜잭션 커밋까지 간다).</p>
 */
public interface OrderStockPort {

    /**
     * 재고를 {@code totalCount}만큼 원자적으로 차감하고(잔여 >= 요청일 때만), 차감에 성공했을 때만 주문·회원 스냅샷·구매
     * 로그를 INSERT한다.
     *
     * @param order    저장할 주문 — 상태·금액·예매자 등 모든 필드를 채운 상태. id는 비어 있어야 한다
     * @param snapshot 주문 시점 회원 스냅샷(주문 연관은 쓰지 않는다)
     * @param logs     타입별 구매 로그(주문 연관은 쓰지 않는다)
     * @return 새 주문 id. 재고가 모자라 아무것도 쓰지 않았으면 빈 값
     */
    Optional<Long> insertOrderDeductingStock(Order order, OrderMemberSnapshot snapshot,
                                             List<TicketPurChaseLog> logs, long totalCount);

    /**
     * 주문을 결제 실패·취소로 확정하며 재고를 되돌린다. 주문 상태가 {@code expectedStatus}일 때만(조건부 UPDATE로 선점)
     * 아래를 한꺼번에 반영한다.
     * <ul>
     *   <li>주문의 상태·결제 금액·취소 금액·취소 시각을 {@code released}(도메인 메서드로 이미 바꾼 값)로 갱신</li>
     *   <li>구매 로그 수량 합계만큼 회차 재고 복원 — 회차가 속한 시즌의 총좌석을 넘으면 복원하지 않는다</li>
     *   <li>구매 로그 수량을 0으로(원래 매수는 originalCount에 남는다)</li>
     *   <li>{@code outboxEvents} 적재</li>
     * </ul>
     * 선점에 실패하면(다른 경로가 먼저 상태를 바꿈) 아무것도 쓰지 않는다.
     */
    ReleaseOutcome releaseOrder(Order released, TicketOrderStatus expectedStatus, List<OutboxEvent> outboxEvents);

    /**
     * @param claimed        상태 선점에 성공해 반영했는지
     * @param restoredCount  복원 대상 수량(구매 로그 수량 합계)
     * @param stockRestored  재고 행을 실제로 갱신했는지 — 총좌석 초과·회차 없음·수량 0이면 false
     */
    record ReleaseOutcome(boolean claimed, long restoredCount, boolean stockRestored) {
    }
}
