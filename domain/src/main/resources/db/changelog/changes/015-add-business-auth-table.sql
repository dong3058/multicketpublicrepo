-- liquibase formatted sql

-- changeset dev:015-add-business-auth-table
-- comment: 사업자 인증 테이블 추가
CREATE TABLE business_auth (
    id            BIGSERIAL       PRIMARY KEY,
    b_no          VARCHAR(10)     NOT NULL,
    start_dt      VARCHAR(8)      NOT NULL,
    p_nm          VARCHAR(100)    NOT NULL,
    admin_checked BOOLEAN         NOT NULL DEFAULT FALSE,
    deleted       BOOLEAN         NOT NULL DEFAULT FALSE,
    member_id     BIGINT          NOT NULL,
    create_date   TIMESTAMP,
    update_date   TIMESTAMP,
    CONSTRAINT uq_business_auth_b_no UNIQUE (b_no),
    CONSTRAINT fk_business_auth_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE INDEX idx_business_auth_member_id ON business_auth (member_id);

-- rollback DROP TABLE IF EXISTS business_auth;
