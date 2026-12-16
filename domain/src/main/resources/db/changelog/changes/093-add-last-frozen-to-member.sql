-- liquibase formatted sql

-- changeset yeogong:093-add-last-frozen-to-member dbms:postgresql
-- comment: 회원이 마지막으로 동결(FROZEN)된 사유(LOGIN_FAILURE / PASSWORD_RESET_FAILURE / ADMIN)와 시각을 남긴다. 관리자·CS 확인용 기록이라
--          사용자 응답에는 쓰지 않고, 동결이 해제돼도 지우지 않는다. 기존 동결 회원은 사유를 알 수 없어 NULL로 둔다.
ALTER TABLE member
    ADD COLUMN IF NOT EXISTS last_frozen_reason VARCHAR(30),
    ADD COLUMN IF NOT EXISTS last_frozen_at TIMESTAMP;

-- rollback ALTER TABLE member DROP COLUMN IF EXISTS last_frozen_reason, DROP COLUMN IF EXISTS last_frozen_at;
