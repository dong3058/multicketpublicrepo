-- liquibase formatted sql

-- changeset yeogong:082-add-event-benefit-push-enabled-to-member
-- comment: task.md 1번 — 알림 설정 3분리(060번 changeset) 중 발송 경로가 없어 보류했던 "이벤트-혜택
--          푸시 수신" 저장 컬럼을 추가한다. order_notification_enabled/email_notification_enabled와
--          동일하게 기본값 true로 채운다 — 발송 기능 자체는 여전히 없어 이 값은 아직 아무 곳에서도
--          읽지 않는다(저장/조회만 가능).
ALTER TABLE member ADD COLUMN IF NOT EXISTS event_benefit_push_enabled BOOLEAN NOT NULL DEFAULT true;

-- rollback ALTER TABLE member DROP COLUMN IF EXISTS event_benefit_push_enabled;
