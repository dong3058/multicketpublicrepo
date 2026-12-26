-- liquibase formatted sql

-- changeset yeogong:127-ticket-purchase-log-discount-snapshot dbms:postgresql
-- comment: 한 주문 안에서 티켓마다 다른 할인을 쓸 수 있게 되어, 주문당 한 벌뿐인 할인 스냅샷(orders.applied_discount_*)으로는
--          어느 티켓에 어떤 할인이 적용됐는지 알 수 없다. 구매 로그 행(티켓 종류·할인이 같은 티켓 묶음)마다 할인 스냅샷을 둔다.
--          과거 주문은 주문 전체에 할인 하나였으므로 주문의 스냅샷을 행에 그대로 복사한다. 할인 금액은 행이 하나뿐인
--          주문만 채운다 — 여러 행이면 행별 금액을 정확히 알 수 없어 null로 둔다.
--          orders.applied_discount_name은 여러 할인명을 이어 담으므로 길이를 늘린다.
--          ticket_type은 원래 VARCHAR(30)이라 enum에서 자유 텍스트로 바뀌어도 컬럼·기존 값('NORMAL')은 그대로 쓴다.
ALTER TABLE ticket_pur_chase_log
    ADD COLUMN IF NOT EXISTS applied_discount_type  VARCHAR(30),
    ADD COLUMN IF NOT EXISTS applied_discount_value VARCHAR(255),
    ADD COLUMN IF NOT EXISTS applied_discount_name  VARCHAR(50),
    ADD COLUMN IF NOT EXISTS discount_amount        BIGINT;

ALTER TABLE orders ALTER COLUMN applied_discount_name TYPE VARCHAR(500);

UPDATE ticket_pur_chase_log l
   SET applied_discount_type  = o.applied_discount_type,
       applied_discount_value = o.applied_discount_value,
       applied_discount_name  = o.applied_discount_name,
       discount_amount        = CASE WHEN NOT EXISTS (SELECT 1 FROM ticket_pur_chase_log other
                                                       WHERE other.order_order_id = l.order_order_id
                                                         AND other.id <> l.id)
                                     THEN o.discount_amount END
  FROM orders o
 WHERE o.order_id = l.order_order_id
   AND o.applied_discount_type IS NOT NULL;

-- rollback ALTER TABLE ticket_pur_chase_log DROP COLUMN IF EXISTS applied_discount_type, DROP COLUMN IF EXISTS applied_discount_value, DROP COLUMN IF EXISTS applied_discount_name, DROP COLUMN IF EXISTS discount_amount;
-- rollback ALTER TABLE orders ALTER COLUMN applied_discount_name TYPE VARCHAR(50) USING LEFT(applied_discount_name, 50);
