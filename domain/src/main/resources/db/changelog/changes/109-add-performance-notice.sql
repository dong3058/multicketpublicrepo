-- liquibase formatted sql

-- changeset yeogong:109-add-performance-notice dbms:postgresql
-- comment: 창작자 공연 공지(performance_notice). ticket_date_id는 회차가 예매 없으면 하드 삭제될 수 있어 FK 없이 값만 둔다.
--          (performance_id, id) 인덱스로 공연별 최근 등록순 커서 페이징을 정렬 없이 범위 스캔한다.
CREATE TABLE IF NOT EXISTS performance_notice (
    id                      BIGSERIAL PRIMARY KEY,
    performance_id          BIGINT       NOT NULL REFERENCES performance (id),
    ticket_date_id          BIGINT,
    ticket_date_enable_date TIMESTAMP,
    title                   VARCHAR(255) NOT NULL,
    content                 TEXT         NOT NULL,
    create_date             TIMESTAMP,
    update_date             TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_performance_notice_performance_id ON performance_notice (performance_id, id);

-- rollback DROP TABLE IF EXISTS performance_notice;
