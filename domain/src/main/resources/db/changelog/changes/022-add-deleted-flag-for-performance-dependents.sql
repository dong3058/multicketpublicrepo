-- liquibase formatted sql

-- changeset yeogong:022-add-deleted-flag-for-performance-dependents
-- comment: 회원 탈퇴/공연 삭제 시 하위 데이터를 soft-delete로 함께 정리하기 위해 deleted 컬럼 추가
ALTER TABLE fcm_token
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE open_run_schedule
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE ticket_date
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE ticket_info
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE ticket_info_change
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE discount_change
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE amount_change
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE open_run_schedule_change
    ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;

-- rollback ALTER TABLE fcm_token DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE open_run_schedule DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE ticket_date DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE ticket_info DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE ticket_info_change DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE discount_change DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE amount_change DROP COLUMN IF EXISTS deleted;
-- rollback ALTER TABLE open_run_schedule_change DROP COLUMN IF EXISTS deleted;
