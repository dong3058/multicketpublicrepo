-- liquibase formatted sql

-- changeset dev:027-add-creator-registration-fields-to-performance
-- comment: performance 테이블에 주최/기획, 예매/관람 유의사항, 문의 안내(자유 텍스트) 컬럼 추가하고
--          문의 번호(inquiry_number)는 문의 안내로 통합되어 제거
ALTER TABLE performance
    ADD COLUMN IF NOT EXISTS organizer VARCHAR(255),
    ADD COLUMN IF NOT EXISTS precautions TEXT,
    ADD COLUMN IF NOT EXISTS inquiry_content TEXT,
    DROP COLUMN IF EXISTS inquiry_number;

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS organizer, DROP COLUMN IF EXISTS precautions, DROP COLUMN IF EXISTS inquiry_content, ADD COLUMN IF NOT EXISTS inquiry_number VARCHAR(255);
