-- liquibase formatted sql

-- changeset dev:008-add-performance-new-columns
-- comment: performance 테이블에 문의번호·인당최대예매수·제휴여부 컬럼 추가
ALTER TABLE performance
    ADD COLUMN IF NOT EXISTS inquiry_number               VARCHAR(255),
    ADD COLUMN IF NOT EXISTS max_reservation_per_person   INTEGER,
    ADD COLUMN IF NOT EXISTS is_affiliated                BOOLEAN NOT NULL DEFAULT FALSE;

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS inquiry_number; ALTER TABLE performance DROP COLUMN IF EXISTS max_reservation_per_person; ALTER TABLE performance DROP COLUMN IF EXISTS is_affiliated;
