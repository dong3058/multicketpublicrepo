-- liquibase formatted sql

-- changeset yeogong:105-add-kopis-send-info-to-performance
-- comment: KOPIS 데이터 송신(kopisrest) — 창작자가 공연 단위로 KOPIS 전송 여부를 고르고, 전송 on일 때만
--          극작가/단독판매 여부/수상실적을 선택 입력한다. 기존 공연은 전송 off(false)로 시작한다.
ALTER TABLE performance ADD COLUMN IF NOT EXISTS kopis_send_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE performance ADD COLUMN IF NOT EXISTS prf_originator VARCHAR(500);
ALTER TABLE performance ADD COLUMN IF NOT EXISTS single_sale BOOLEAN;
ALTER TABLE performance ADD COLUMN IF NOT EXISTS awards VARCHAR(500);

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS awards;
-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS single_sale;
-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS prf_originator;
-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS kopis_send_enabled;
