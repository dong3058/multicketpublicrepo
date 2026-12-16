-- liquibase formatted sql

-- changeset yeogong:068-add-discount-name
-- comment: task.md 6-1 — 창작자가 할인 종류를 구분해 부를 수 있는 '할인명' 필드를 신설한다.
--          기존 discount/discount_change 모두 discountType+discountValue만으로는 화면에 표시할
--          이름이 없어("PERCENT 10" 같은 값만 보여줘야 했음) 추가한다. nullable로 두어 기존 row는
--          백필 없이 그대로 둔다(프론트가 새 등록/수정부터 채워 넣음).
ALTER TABLE discount ADD COLUMN IF NOT EXISTS discount_name VARCHAR(50);
ALTER TABLE discount_change ADD COLUMN IF NOT EXISTS discount_name VARCHAR(50);

-- rollback ALTER TABLE discount DROP COLUMN IF EXISTS discount_name;
-- rollback ALTER TABLE discount_change DROP COLUMN IF EXISTS discount_name;
