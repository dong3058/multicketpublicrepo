-- liquibase formatted sql

-- changeset dev:010-add-purchase-fields-to-user-log
ALTER TABLE user_log ADD COLUMN IF NOT EXISTS performance_id BIGINT;
ALTER TABLE user_log ADD COLUMN IF NOT EXISTS enable_date    TIMESTAMP;

-- rollback ALTER TABLE user_log DROP COLUMN IF EXISTS performance_id; ALTER TABLE user_log DROP COLUMN IF EXISTS enable_date;
