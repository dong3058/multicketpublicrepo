-- liquibase formatted sql

-- changeset yeogong:128-drop-orders-applied-discount-name dbms:postgresql
-- comment: 할인명은 구매 로그 행(ticket_pur_chase_log.applied_discount_name)이 티켓별로 갖고, 주문 단위 할인명은 조회할 때 구매
--          로그에서 이어 붙인다. 같은 값을 주문에 중복 저장하던 컬럼을 지운다. 과거 주문의 할인명은 127에서 구매 로그로
--          이미 복사했다.
ALTER TABLE orders DROP COLUMN IF EXISTS applied_discount_name;

-- rollback ALTER TABLE orders ADD COLUMN IF NOT EXISTS applied_discount_name VARCHAR(500);
-- rollback UPDATE orders o SET applied_discount_name = n.names FROM (SELECT d.order_order_id, STRING_AGG(d.applied_discount_name, ', ' ORDER BY d.first_id) AS names FROM (SELECT order_order_id, applied_discount_type, applied_discount_value, applied_discount_name, MIN(id) AS first_id FROM ticket_pur_chase_log WHERE applied_discount_name IS NOT NULL GROUP BY order_order_id, applied_discount_type, applied_discount_value, applied_discount_name) d GROUP BY d.order_order_id) n WHERE o.order_id = n.order_order_id;
