-- liquibase formatted sql

-- changeset yeogong:057-add-notification-enabled-to-member
-- comment: member에 알림(FCM 푸시) 수신 동의 여부 컬럼 추가(task.md fcm-token 4번). 기존 회원은
--          별도 동의 절차 없이 이미 알림을 받고 있었으므로 기본값 true로 채운다.
ALTER TABLE member ADD COLUMN IF NOT EXISTS notification_enabled BOOLEAN NOT NULL DEFAULT true;

-- rollback ALTER TABLE member DROP COLUMN IF EXISTS notification_enabled;
