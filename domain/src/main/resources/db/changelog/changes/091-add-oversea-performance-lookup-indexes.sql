-- liquibase formatted sql

-- changeset yeogong:091-add-oversea-performance-lookup-indexes dbms:postgresql
-- comment: OverseaAdvanceRepository 목록 조회에 쓰이는데 인덱스가 없던 컬럼을 추가한다. name/city는
--          keyword 필터(ILIKE)로 함께 쓰이는데 name에는 002-add-trigram-indexes.sql에서 이미 trgm GIN을
--          걸어뒀지만 city는 빠져 있었다. start_date/id는 getPerformances()의 키셋 페이지네이션 커서
--          조건(dateCursorCondition)과 정렬(ORDER BY start_date DESC, id DESC)에 그대로 대응하는 복합
--          인덱스다. country_tag(값 4종, EXPLAIN상 플래너가 쓰지 않음)와 country(캐시된 드문 집계 쿼리)는
--          효과가 작아 걸지 않는다.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_oversea_performance_city_trgm
    ON oversea_performance USING GIN (city gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_oversea_performance_start_date_id
    ON oversea_performance (start_date DESC, id DESC);

-- rollback DROP INDEX IF EXISTS idx_oversea_performance_start_date_id;
-- rollback DROP INDEX IF EXISTS idx_oversea_performance_city_trgm;
