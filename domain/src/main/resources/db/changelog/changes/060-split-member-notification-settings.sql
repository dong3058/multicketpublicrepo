-- liquibase formatted sql

-- changeset yeogong:060-split-member-notification-settings
-- comment: 알림 설정을 주문 관련 알림 수신 / 이벤트-혜택 푸시 수신 / 이메일 알림 수신 3가지로
--          분리하는 작업의 일부(task.md). 이벤트-혜택 푸시는 아직 발송 경로 자체가 없어 이번에는
--          제외하고, 기존 notification_enabled(FCM 푸시, 사실상 전부 주문/티켓 알림이었음)를
--          order_notification_enabled로 이름만 명확히 바꾸고, email_notification_enabled를 새로
--          추가한다. 기존 회원은 지금까지 알림을 받고 있었으므로 두 컬럼 다 기본값 true로 채운다.
ALTER TABLE member RENAME COLUMN notification_enabled TO order_notification_enabled;
ALTER TABLE member ADD COLUMN IF NOT EXISTS email_notification_enabled BOOLEAN NOT NULL DEFAULT true;

-- rollback ALTER TABLE member RENAME COLUMN order_notification_enabled TO notification_enabled;
-- rollback ALTER TABLE member DROP COLUMN IF EXISTS email_notification_enabled;
