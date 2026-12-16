-- liquibase formatted sql

-- changeset dev:004-add-ci-hash-column
-- comment: CI 단방향 암호화(HMAC-SHA256+pepper) 저장 컬럼 추가
--          HmacSHA256 출력: 32bytes → hex → 64자, UNIQUE 제약으로 동일인 중복 인증 방지

ALTER TABLE member
    ADD COLUMN IF NOT EXISTS ci_hash VARCHAR(64) UNIQUE;
