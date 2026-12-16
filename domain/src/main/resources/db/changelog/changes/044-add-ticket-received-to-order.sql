-- liquibase formatted sql

-- changeset dev:044-add-ticket-received-to-order
-- comment: orders.ticket_received 컬럼 추가 — 창작자가 현장에서 티켓 수령(입장) 여부를 체크하는 용도.
--          기본값 false, Order.markTicketReceived()를 통해서만 true로 바뀌며 이후 되돌릴 수 없다.

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS ticket_received BOOLEAN NOT NULL DEFAULT FALSE;

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS ticket_received;
