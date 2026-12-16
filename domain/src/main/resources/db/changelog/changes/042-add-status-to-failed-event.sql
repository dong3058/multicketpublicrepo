-- liquibase formatted sql

-- changeset yeogong:042-add-status-to-failed-event
-- comment: FailedEvent 관리자 처리 상태(PENDING/COMPLETE) 컬럼 추가. 기존 row는 전부 PENDING으로 채운다.
ALTER TABLE failed_event ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'PENDING';

CREATE INDEX IF NOT EXISTS idx_failed_event_status ON failed_event (status);

-- rollback ALTER TABLE failed_event DROP COLUMN status;
