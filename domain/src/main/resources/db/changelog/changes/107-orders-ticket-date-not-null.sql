-- liquibase formatted sql

-- changeset yeogong:107-orders-ticket-date-not-null dbms:postgresql
-- preconditions onFail:HALT onError:HALT
-- precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM orders WHERE ticket_date_id IS NULL
-- comment: 주문은 항상 회차에 묶이므로 orders.ticket_date_id에 NOT NULL을 건다. 주문 생성 경로
--          (TicketOrderTransactionService.createOrderAndDeduct)는 회차를 반드시 채우고, 주문이 붙은 회차는 FK로
--          하드 삭제가 막혀 있지만, 컬럼 자체는 NULL을 허용해 참조를 비우는 기능이 나중에 생기면 KOPIS ticketList
--          (회차를 보지 않음)와 일별/월별 집계(회차 기준)가 서로 다른 주문을 보게 된다(KOPIS 1021 거절). 이미
--          NULL인 행이 있으면 제약을 걸 수 없으므로 precondition으로 확인하고, 있으면 기동을 멈춘다(HALT) —
--          그 행은 사람이 보고 정리해야 한다(조용히 건너뛰면 제약이 빠진 채로 남는다).
ALTER TABLE orders ALTER COLUMN ticket_date_id SET NOT NULL;

-- rollback ALTER TABLE orders ALTER COLUMN ticket_date_id DROP NOT NULL;
