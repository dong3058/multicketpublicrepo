-- liquibase formatted sql

-- changeset yeogong:112-add-inbox-event-lease-until
-- comment: inbox_event 처리권(lease) 만료 시각. 처리 중(RECEIVED)인 이벤트가 재전달돼도 lease가 남아 있으면 건너뛰고,
--          만료됐거나 NULL(컬럼 추가 전 행)이면 다시 잡는다.
ALTER TABLE inbox_event ADD COLUMN lease_until TIMESTAMP;

-- rollback ALTER TABLE inbox_event DROP COLUMN IF EXISTS lease_until;
