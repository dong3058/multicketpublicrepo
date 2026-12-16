-- liquibase formatted sql

-- changeset dev:035-encrypt-business-auth-account-number
-- comment: business_auth.account_number를 phone_number(member)와 동일한 AES-256-GCM(IV+ciphertext+GCM_TAG,
--          Base64) 방식으로 암호화 저장하도록 전환하면서 컬럼을 VARCHAR(100)으로 확장한다
--          (참고: 003-expand-phone-number-column.sql). 암호화 전환 시점 이전에 저장된 평문 값은
--          AccountNumberConverter가 복호화 실패 시 원본을 그대로 반환하도록 처리해 호환된다.
ALTER TABLE business_auth
    ALTER COLUMN account_number TYPE VARCHAR(100);

-- rollback ALTER TABLE business_auth ALTER COLUMN account_number TYPE VARCHAR(50);
