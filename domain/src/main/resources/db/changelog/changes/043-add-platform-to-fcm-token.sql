-- liquibase formatted sql

-- changeset yeogong:043-add-platform-to-fcm-token
-- comment: FcmToken에 발급 플랫폼(ANDROID/IOS/WEB) 컬럼 추가. 기존 row는 플랫폼을 알 수 없어 임시로 ANDROID로 채운다.
ALTER TABLE fcm_token ADD COLUMN IF NOT EXISTS platform VARCHAR(20) NOT NULL DEFAULT 'ANDROID';

-- rollback ALTER TABLE fcm_token DROP COLUMN platform;
