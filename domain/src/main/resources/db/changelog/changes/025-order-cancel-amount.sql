-- liquibase formatted sql

-- changeset dev:025-order-cancel-amount
-- comment: orders.cancel_amount 컬럼 추가 — Order.cancelAmount 필드(취소·환불 실패 시 환불 금액) 매핑 누락 수정.
--          엔티티에는 이미 존재했지만(cancelOrder/failPayment에서 기록) 어떤 마이그레이션에도 컬럼 생성이
--          빠져 있어 Liquibase 전용 환경(ddl-auto: none)에서는 취소·실패 처리 시 SQL 오류가 발생하는 상태였다.

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS cancel_amount BIGINT NOT NULL DEFAULT 0;

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS cancel_amount;
