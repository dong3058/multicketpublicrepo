-- liquibase formatted sql

-- changeset dev:009-add-inquiry-table
-- comment: 문의 테이블 추가
CREATE TABLE inquiry (
    id              BIGSERIAL       PRIMARY KEY,
    member_id       BIGINT          NOT NULL,
    title           VARCHAR(255)    NOT NULL,
    description     TEXT            NOT NULL,
    inquiry_status  VARCHAR(20)     NOT NULL,
    inquiry_type    VARCHAR(30)     NOT NULL,
    inquiry_ref_id  BIGINT,
    create_date     TIMESTAMP,
    update_date     TIMESTAMP,
    CONSTRAINT fk_inquiry_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE INDEX idx_inquiry_member_id ON inquiry (member_id);
CREATE INDEX idx_inquiry_status    ON inquiry (inquiry_status);

-- rollback DROP TABLE IF EXISTS inquiry;
