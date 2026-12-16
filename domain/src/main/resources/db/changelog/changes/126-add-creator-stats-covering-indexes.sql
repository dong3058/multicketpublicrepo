-- liquibase formatted sql

-- changeset yeogong:126-add-creator-stats-covering-indexes dbms:postgresql
-- comment: 창작자 대시보드의 회차별 점유율(getSessionOccupancy)·시즌 지정 일별 추이(findDailyBookingTrend)·시즌 지정 D-Day 분포
--          (countPaidOrdersByDday)는 모두 "회차 → 그 회차 주문 전부"를 훑는다. 기존 인덱스(ticket_date_id, member_id, 상태)로는
--          주문 행마다 테이블을 다시 읽고, 점유율은 주문마다 ticket_pur_chase_log도 다시 읽었다(회차 주문 2만 건에서 점유율 42ms,
--          추이 20ms, D-Day 18ms). 쿼리가 쓰는 컬럼을 INCLUDE로 인덱스에 함께 담아 테이블을 읽지 않는 인덱스 전용 스캔으로 바꾼다
--          (같은 데이터에서 26ms·12ms·9ms). 인덱스 전용 스캔은 최근 바뀐 페이지만큼은 테이블을 확인하므로, 효과는 autovacuum이
--          따라잡은 정도에 따라 달라진다.
--          ticket_pur_chase_log는 기존 order_order_id 단일 인덱스를 count를 포함한 인덱스로 바꾼다 — 같은 조회를 모두 대신하므로
--          두 개를 함께 둘 이유가 없다.
CREATE INDEX IF NOT EXISTS idx_orders_ticket_date_status_cover
    ON orders (ticket_date_id, ticket_order_status) INCLUDE (order_id, performance_id, paid_at, enable_date);

CREATE INDEX IF NOT EXISTS idx_ticket_pur_chase_log_order_count
    ON ticket_pur_chase_log (order_order_id) INCLUDE (count);

DROP INDEX IF EXISTS idx_ticket_pur_chase_log_order;

-- rollback CREATE INDEX IF NOT EXISTS idx_ticket_pur_chase_log_order ON ticket_pur_chase_log (order_order_id);
-- rollback DROP INDEX IF EXISTS idx_ticket_pur_chase_log_order_count;
-- rollback DROP INDEX IF EXISTS idx_orders_ticket_date_status_cover;
