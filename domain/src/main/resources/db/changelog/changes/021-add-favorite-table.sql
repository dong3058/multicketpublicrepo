-- liquibase formatted sql

-- changeset yeogong:021-add-favorite-table
-- comment: 회원의 공연 즐겨찾기 테이블 추가
CREATE TABLE IF NOT EXISTS favorite (
    id             BIGSERIAL    PRIMARY KEY,
    member_id      BIGINT       NOT NULL REFERENCES member(id),
    performance_id BIGINT       NOT NULL REFERENCES performance(id),
    deleted        BOOLEAN      NOT NULL DEFAULT FALSE,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP,
    CONSTRAINT uq_favorite_member_performance UNIQUE (member_id, performance_id)
);

CREATE INDEX IF NOT EXISTS idx_favorite_member_id ON favorite (member_id);
CREATE INDEX IF NOT EXISTS idx_favorite_performance_id ON favorite (performance_id);

-- rollback DROP TABLE IF EXISTS favorite;
