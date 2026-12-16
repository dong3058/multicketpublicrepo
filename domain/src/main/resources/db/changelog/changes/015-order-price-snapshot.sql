-- liquibase formatted sql

-- changeset dev:015-order-price-snapshot
-- comment: UPDATE+snapshot 방식 전환 — orders에 결제 스냅샷 컬럼 추가, ticket_pur_chase_log에 unit_price 추가, FK 제거

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS paid_amount            BIGINT,
    ADD COLUMN IF NOT EXISTS applied_discount_type  VARCHAR(30),
    ADD COLUMN IF NOT EXISTS applied_discount_value VARCHAR(255);

ALTER TABLE orders DROP COLUMN IF EXISTS discount_id CASCADE;

ALTER TABLE ticket_pur_chase_log
    ADD COLUMN IF NOT EXISTS unit_price BIGINT;

ALTER TABLE ticket_pur_chase_log DROP COLUMN IF EXISTS ticket_info_id CASCADE;

-- rollback ALTER TABLE orders ADD COLUMN IF NOT EXISTS discount_id BIGINT; ALTER TABLE orders DROP COLUMN IF EXISTS paid_amount; ALTER TABLE orders DROP COLUMN IF EXISTS applied_discount_type; ALTER TABLE orders DROP COLUMN IF EXISTS applied_discount_value; ALTER TABLE ticket_pur_chase_log ADD COLUMN IF NOT EXISTS ticket_info_id BIGINT; ALTER TABLE ticket_pur_chase_log DROP COLUMN IF EXISTS unit_price;
