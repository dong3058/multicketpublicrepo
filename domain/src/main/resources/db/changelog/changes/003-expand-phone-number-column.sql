-- liquibase formatted sql

-- changeset dev:003-expand-phone-number-column
-- comment: phone_number 컬럼을 AES-256-GCM 암호화 후 Base64 값 수용을 위해 VARCHAR(100)으로 확장
--          암호화 출력: IV(12B) + ciphertext + GCM_TAG(16B) → Base64 ≈ 52자

ALTER TABLE member
    ALTER COLUMN phone_number TYPE VARCHAR(100);
