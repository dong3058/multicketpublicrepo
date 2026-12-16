-- liquibase formatted sql

-- changeset yeogong:016-open-run-price-change
-- comment: 오픈런 가격정책 예약 변경 테이블 추가

CREATE TABLE IF NOT EXISTS ticket_info_change (
    id             BIGSERIAL PRIMARY KEY,
    performance_id BIGINT NOT NULL REFERENCES performance(id),
    change_type    VARCHAR(10) NOT NULL,
    ticket_info_id BIGINT,
    ticket_type    VARCHAR(30),
    price          BIGINT,
    effective_from TIMESTAMP NOT NULL,
    applied        BOOLEAN NOT NULL DEFAULT FALSE,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_tic_unapplied ON ticket_info_change (applied, effective_from) WHERE applied = FALSE;

CREATE TABLE IF NOT EXISTS discount_change (
    id             BIGSERIAL PRIMARY KEY,
    performance_id BIGINT NOT NULL REFERENCES performance(id),
    change_type    VARCHAR(10) NOT NULL,
    discount_id    BIGINT,
    discount_type  VARCHAR(30),
    discount_value VARCHAR(255),
    effective_from TIMESTAMP NOT NULL,
    applied        BOOLEAN NOT NULL DEFAULT FALSE,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_dc_unapplied ON discount_change (applied, effective_from) WHERE applied = FALSE;

-- rollback DROP TABLE IF EXISTS discount_change; DROP TABLE IF EXISTS ticket_info_change;
