-- liquibase formatted sql

-- changeset dong3058:077-order-applied-discount-name
-- comment: task.md "orderlistdto에 discountname데이터도 첨부한다. 스냅샷 데이터 취급이므로 discount id값
--          자체는 첨부하지아니한다" — orders.applied_discount_type/applied_discount_value와 동일한
--          스냅샷 패턴으로 orders.applied_discount_name을 추가한다. discount id 컬럼은 애초에 orders에
--          존재하지 않는다(할인은 언제든 이름이 바뀌거나 삭제될 수 있는 살아있는 데이터라 주문 시점
--          이름을 그대로 복제해 두는 방식). nullable로 두어 이 컬럼이 생기기 전(과거)에 생성된 주문과
--          할인 미적용 주문(null) 모두 값이 없는 채로 남는다.
ALTER TABLE orders ADD COLUMN IF NOT EXISTS applied_discount_name VARCHAR(50);

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS applied_discount_name;
