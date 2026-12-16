-- liquibase formatted sql

-- changeset yeogong:100-add-oversea-performance-group dbms:postgresql
-- comment: 해외 공연을 "같은 공연(attraction) + 같은 공연장(venue)" 묶음 단위 카드로 보여주기 위해 묶음 테이블을
--          만든다. 회차(oversea_performance)는 그대로 두고 group_key/group_id로 묶음에 연결한다. 스키마만 바꾸고,
--          기존 회차의 묶음 키·묶음 생성·즐겨찾기(ref_id: 회차 id → 묶음 id) 변환은 overseaGroupBackfillJob이 한다.
--          조회(목록 검색·즐겨찾기·자동완성)는 이제 묶음 테이블만 읽으므로, 회차 테이블의 검색 인덱스는 묶음
--          테이블로 옮긴다. 회차 테이블은 수집 배치가 파싱한 원본을 담는 용도만 남는다.
CREATE TABLE IF NOT EXISTS oversea_performance_group (
    id               BIGSERIAL     PRIMARY KEY,
    group_key        VARCHAR(512)  NOT NULL UNIQUE,
    key_type         VARCHAR(20)   NOT NULL,
    ticketmaster_id  VARCHAR(255),
    name             VARCHAR(255),
    genre_id         VARCHAR(255),
    url              VARCHAR(1000),
    image_url        VARCHAR(1000),
    venue_name       VARCHAR(255),
    city             VARCHAR(255),
    country          VARCHAR(50),
    country_tag      VARCHAR(20),
    start_date       DATE,
    end_date         DATE,
    sales_start_date TIMESTAMP,
    sales_end_date   TIMESTAMP,
    event_count      INTEGER       NOT NULL DEFAULT 0,
    -- 회차가 다른 묶음으로 옮겨갈 때 옮겨간 묶음 id. 이 묶음이 비면 정리 단계가 즐겨찾기를 그쪽으로 넘기고 지운다.
    merged_into_group_id BIGINT,
    create_date      TIMESTAMP,
    update_date      TIMESTAMP
);

ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS attraction_id VARCHAR(64);
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS venue_id VARCHAR(64);
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS group_key VARCHAR(512);
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS group_id BIGINT;
-- EVENT 묶음 백필(overseaGroupBackfillJob)이 상세 API로 attraction/venue를 확인한 시각. NULL이면 대상이다.
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS group_key_synced_at TIMESTAMP;

-- 묶음 id를 기존 회차 id보다 큰 값부터 쓴다. 백필이 끝나기 전까지 즐겨찾기 ref_id에는 회차 id(옛 값)와 묶음 id(새로
-- 찜한 값)가 섞이는데, 두 id 범위가 겹치지 않아야 백필이 옛 값만 골라 바꿀 수 있다(OverseaPerformanceGroupJdbcRepository
-- .migrateLegacyFavorites). 데이터는 바꾸지 않고 시퀀스 시작점만 옮긴다.
SELECT setval(pg_get_serial_sequence('oversea_performance_group', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 0) FROM oversea_performance), 1));

CREATE INDEX IF NOT EXISTS idx_oversea_performance_group_id ON oversea_performance (group_id);
CREATE INDEX IF NOT EXISTS idx_oversea_performance_group_key ON oversea_performance (group_key);

CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS idx_oversea_performance_group_start_date_id
    ON oversea_performance_group (start_date DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_oversea_performance_group_name_trgm
    ON oversea_performance_group USING GIN (name gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_oversea_performance_group_city_trgm
    ON oversea_performance_group USING GIN (city gin_trgm_ops);

-- 회차 테이블의 검색 인덱스(002 name trgm, 091 city trgm·start_date/id)는 위 묶음 인덱스로 대체됐다.
DROP INDEX IF EXISTS idx_oversea_performance_name_trgm;
DROP INDEX IF EXISTS idx_oversea_performance_city_trgm;
DROP INDEX IF EXISTS idx_oversea_performance_start_date_id;

-- rollback CREATE INDEX IF NOT EXISTS idx_oversea_performance_start_date_id ON oversea_performance (start_date DESC, id DESC);
-- rollback CREATE INDEX IF NOT EXISTS idx_oversea_performance_city_trgm ON oversea_performance USING GIN (city gin_trgm_ops);
-- rollback CREATE INDEX IF NOT EXISTS idx_oversea_performance_name_trgm ON oversea_performance USING GIN (name gin_trgm_ops);
-- rollback DROP INDEX IF EXISTS idx_oversea_performance_group_city_trgm;
-- rollback DROP INDEX IF EXISTS idx_oversea_performance_group_name_trgm;
-- rollback DROP INDEX IF EXISTS idx_oversea_performance_group_start_date_id;
-- rollback DROP INDEX IF EXISTS idx_oversea_performance_group_key;
-- rollback DROP INDEX IF EXISTS idx_oversea_performance_group_id;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS group_key_synced_at;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS group_id;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS group_key;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS venue_id;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS attraction_id;
-- rollback DROP TABLE IF EXISTS oversea_performance_group;
