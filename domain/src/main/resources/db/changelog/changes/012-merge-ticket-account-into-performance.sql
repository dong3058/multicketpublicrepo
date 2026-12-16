-- liquibase formatted sql

-- changeset dev:012-merge-ticket-account-into-performance
-- comment: ticket_account 1:1 브릿지 엔티티 제거 — amount·performance_days를 performance로 이관, 자식 테이블 FK를 performance_id로 교체

-- ── 1. performance: ticket_amount, performance_days 컬럼 추가 ──────────────────
ALTER TABLE performance
    ADD COLUMN IF NOT EXISTS ticket_amount    BIGINT,
    ADD COLUMN IF NOT EXISTS performance_days INTEGER;

-- ── 2. open_run_schedule 테이블 생성 ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS open_run_schedule (
    id             BIGSERIAL PRIMARY KEY,
    performance_id BIGINT    NOT NULL REFERENCES performance(id),
    day_mask       INTEGER   NOT NULL,
    time           TIME      NOT NULL
);
ALTER TABLE open_run_schedule
    ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);
ALTER TABLE open_run_schedule
    DROP COLUMN IF EXISTS ticket_account_id CASCADE;

-- ── 3. ticket_date: performance_id 컬럼 추가 ─────────────────────────────────
ALTER TABLE ticket_date
    ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);

-- ── 4. ticket_info: performance_id 컬럼 추가 ─────────────────────────────────
ALTER TABLE ticket_info
    ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);

-- ── 5. discount: performance_id 컬럼 추가 ────────────────────────────────────
ALTER TABLE discount
    ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);

-- ── 6. 구 ticket_account_id 컬럼 제거 (FK 포함 CASCADE) ─────────────────────
ALTER TABLE ticket_date DROP COLUMN IF EXISTS ticket_account_id CASCADE;
ALTER TABLE ticket_info DROP COLUMN IF EXISTS ticket_account_id CASCADE;
ALTER TABLE discount    DROP COLUMN IF EXISTS ticket_account_id CASCADE;

-- ── 7. orders: performance_id 추가 ───────────────────────────────────────────
ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);

-- ── 8. ticket_account 테이블 삭제 ────────────────────────────────────────────
DROP TABLE IF EXISTS ticket_account;

-- rollback DROP TABLE IF EXISTS ticket_account;
-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS ticket_amount; ALTER TABLE performance DROP COLUMN IF EXISTS performance_days;
-- rollback DROP TABLE IF EXISTS open_run_schedule;
-- rollback ALTER TABLE ticket_date ADD COLUMN IF NOT EXISTS ticket_account_id BIGINT; ALTER TABLE ticket_info ADD COLUMN IF NOT EXISTS ticket_account_id BIGINT; ALTER TABLE discount ADD COLUMN IF NOT EXISTS ticket_account_id BIGINT;
-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS performance_id;
