-- liquibase formatted sql

-- changeset dev:024-order-ticket-date-snapshot
-- comment: orders에 ticket_date.enable_date 스냅샷 컬럼 추가 — 통계/목록 조회에서 ticket_date 조인 제거

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS enable_date TIMESTAMP;

UPDATE orders o
SET enable_date = td.enable_date
FROM ticket_date td
WHERE o.ticket_date_id = td.id
  AND o.enable_date IS NULL;

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS enable_date;
