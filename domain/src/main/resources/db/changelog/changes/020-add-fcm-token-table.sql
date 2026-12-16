-- liquibase formatted sql

-- changeset yeogong:020-add-fcm-token-table
-- comment: FCM 푸시 토큰 저장 테이블 추가
CREATE TABLE IF NOT EXISTS fcm_token (
    id          BIGSERIAL    PRIMARY KEY,
    member_id   BIGINT       NOT NULL REFERENCES member(id),
    token       VARCHAR(255) NOT NULL,
    create_date TIMESTAMP,
    update_date TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_fcm_token_member_id ON fcm_token (member_id);

-- rollback DROP TABLE IF EXISTS fcm_token;
