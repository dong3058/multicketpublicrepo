-- liquibase formatted sql

-- changeset yeogong:023-add-failed-event-table
-- comment: RabbitMQ DLQ까지 밀려나 재시도가 소진된 메시지를 기록하는 테이블 추가
CREATE TABLE IF NOT EXISTS failed_event (
    id             BIGSERIAL    PRIMARY KEY,
    event_type     VARCHAR(50)  NOT NULL,
    target         VARCHAR(255),
    description    VARCHAR(500),
    origin_queue   VARCHAR(100) NOT NULL,
    failure_reason TEXT,
    payload        TEXT,
    occurred_at    TIMESTAMP    NOT NULL,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_failed_event_event_type ON failed_event (event_type);
CREATE INDEX IF NOT EXISTS idx_failed_event_occurred_at ON failed_event (occurred_at);

-- rollback DROP TABLE IF EXISTS failed_event;
