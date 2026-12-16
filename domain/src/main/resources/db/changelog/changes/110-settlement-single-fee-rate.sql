-- liquibase formatted sql

-- changeset yeogong:110-settlement-single-fee-rate
-- comment: 정산 수수료를 플랫폼·PG 정수 퍼센트 두 개(fee_rate_percent, pg_fee_rate_percent)에서 소수점을
--          담을 수 있는 단일 수수료율(fee_rate, 예: 6.50)로 바꾼다. 기존 행은 두 비율의 합을 그대로 옮겨
--          당시 계산 근거를 보존한다.
ALTER TABLE settlement ADD COLUMN fee_rate NUMERIC(5, 2) NOT NULL DEFAULT 0;
UPDATE settlement SET fee_rate = COALESCE(fee_rate_percent, 0) + COALESCE(pg_fee_rate_percent, 0);
ALTER TABLE settlement DROP COLUMN fee_rate_percent;
ALTER TABLE settlement DROP COLUMN pg_fee_rate_percent;

-- rollback ALTER TABLE settlement ADD COLUMN fee_rate_percent INTEGER;
-- rollback ALTER TABLE settlement ADD COLUMN pg_fee_rate_percent INTEGER NOT NULL DEFAULT 0;
-- rollback UPDATE settlement SET fee_rate_percent = FLOOR(fee_rate)::INTEGER;
-- rollback ALTER TABLE settlement DROP COLUMN fee_rate;
