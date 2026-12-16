-- liquibase formatted sql

-- changeset yeogong:018-fix-open-run-schedule-columns
-- comment: open_run_schedule 테이블을 OpenRunSchedule 엔티티(BaseTime 상속, start_time 컬럼명)에 맞게 수정

ALTER TABLE open_run_schedule
    RENAME COLUMN time TO start_time;

ALTER TABLE open_run_schedule
    ADD COLUMN IF NOT EXISTS create_date TIMESTAMP,
    ADD COLUMN IF NOT EXISTS update_date TIMESTAMP;

-- rollback ALTER TABLE open_run_schedule RENAME COLUMN start_time TO time;
-- rollback ALTER TABLE open_run_schedule DROP COLUMN IF EXISTS create_date;
-- rollback ALTER TABLE open_run_schedule DROP COLUMN IF EXISTS update_date;
