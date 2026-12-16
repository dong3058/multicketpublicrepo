-- liquibase formatted sql

-- changeset yeogong:098-drop-orders-member-ticketdate-unique-active
-- comment: 회원+회차당 활성(PENDING/SUCCESS) 주문을 1건으로 묶던 부분 유니크 인덱스(087)를 제거한다.
--          인당 구매 제한이 "회차당 주문 1건"에서 "회차당 누적 매수(ticket_pur_chase_log.count 합계)
--          <= performance.max_reservation_per_person"으로 바뀌어 같은 회차에 주문을 여러 건 가질 수 있게
--          됐고, 같은 회원의 동시 예매 경쟁은 애플리케이션의 회원 단위 락(MemberPurchaseLock)이 순차 처리로 막는다.
DROP INDEX IF EXISTS uq_orders_member_ticket_date_active;

-- rollback CREATE UNIQUE INDEX IF NOT EXISTS uq_orders_member_ticket_date_active ON orders (member_id, ticket_date_id, ticket_order_status) WHERE ticket_order_status IN ('PENDING', 'SUCCESS');
