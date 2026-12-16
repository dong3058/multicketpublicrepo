-- liquibase formatted sql

-- changeset yeogong:017-open-run-pending-schema-update
-- comment: pending 변경 테이블 구조 개선 (change_type/id 컬럼 제거) 및 amount_change, open_run_schedule_change 테이블 추가

-- ticket_info_change: change_type, ticket_info_id 제거 (full-replace 방식으로 변경)
ALTER TABLE ticket_info_change
    DROP COLUMN IF EXISTS change_type,
    DROP COLUMN IF EXISTS ticket_info_id;

-- ticket_type, price는 이제 NOT NULL이 되어야 하지만 기존 데이터 호환을 위해 nullable 유지

-- discount_change: change_type, discount_id 제거 (full-replace 방식으로 변경)
ALTER TABLE discount_change
    DROP COLUMN IF EXISTS change_type,
    DROP COLUMN IF EXISTS discount_id;

-- amount_change 테이블 추가
CREATE TABLE IF NOT EXISTS amount_change (
    id             BIGSERIAL PRIMARY KEY,
    performance_id BIGINT NOT NULL REFERENCES performance(id),
    amount         BIGINT NOT NULL,
    effective_from TIMESTAMP NOT NULL,
    applied        BOOLEAN NOT NULL DEFAULT FALSE,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_ac_unapplied ON amount_change (applied, effective_from) WHERE applied = FALSE;

-- open_run_schedule_change 테이블 추가
CREATE TABLE IF NOT EXISTS open_run_schedule_change (
    id             BIGSERIAL PRIMARY KEY,
    performance_id BIGINT NOT NULL REFERENCES performance(id),
    day_mask       INTEGER NOT NULL,
    start_time     TIME NOT NULL,
    effective_from TIMESTAMP NOT NULL,
    applied        BOOLEAN NOT NULL DEFAULT FALSE,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_orsc_unapplied ON open_run_schedule_change (applied, effective_from) WHERE applied = FALSE;

-- rollback ALTER TABLE ticket_info_change ADD COLUMN change_type VARCHAR(10), ADD COLUMN ticket_info_id BIGINT;
-- rollback ALTER TABLE discount_change ADD COLUMN change_type VARCHAR(10), ADD COLUMN discount_id BIGINT;
-- rollback DROP TABLE IF EXISTS open_run_schedule_change;
-- rollback DROP TABLE IF EXISTS amount_change;
