-- liquibase formatted sql

-- changeset yeogong:113-add-festival-group dbms:postgresql
-- comment: 연극제·축제 탭 카드용 축제 묶음 테이블. 같은 축제·같은 연도의 축제 공연을 공연명에서 뽑은 축제명으로 묶는다.
--          공연은 performance.festival_group_id로 연결되고, 카드 값은 KOPIS 수집 배치의 묶음 재계산 단계가 채운다.
--          관리자 숨기기(hidden)·합치기(merged_into_group_id)는 묶음 행에 남겨 다음 재계산에도 유지된다.
CREATE TABLE IF NOT EXISTS festival_group (
    id                             BIGSERIAL     PRIMARY KEY,
    group_key                      VARCHAR(512)  NOT NULL UNIQUE,
    name                           VARCHAR(255),
    round_no                       INTEGER,
    festival_year                  INTEGER       NOT NULL,
    start_date                     TIMESTAMP,
    end_date                       TIMESTAMP,
    poster_url                     VARCHAR(1000),
    representative_performance_id  BIGINT,
    performance_count              INTEGER       NOT NULL DEFAULT 0,
    hidden                         BOOLEAN       NOT NULL DEFAULT FALSE,
    merged_into_group_id           BIGINT,
    create_date                    TIMESTAMP,
    update_date                    TIMESTAMP
);

ALTER TABLE performance ADD COLUMN IF NOT EXISTS festival_group_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_performance_festival_group_id ON performance (festival_group_id);
CREATE INDEX IF NOT EXISTS idx_festival_group_start_date_id ON festival_group (start_date, id);
