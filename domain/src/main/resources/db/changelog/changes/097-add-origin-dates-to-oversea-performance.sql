-- liquibase formatted sql

-- changeset yeogong:097-add-origin-dates-to-oversea-performance
-- comment: 해외 공연(oversea_performance)에 Ticketmaster 원본 메타데이터를 추가한다. 조회·필터·정렬과 응답은
--          기존 컬럼을 그대로 쓴다. 값은 overseaOriginBackfillJob이 공연별로 상세 API를 다시 조회해 채우며,
--          origin_synced_at이 NULL인 행이 백필 대상이다.
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS origin_timezone VARCHAR(64);
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS span_multiple_days BOOLEAN;
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS origin_synced_at TIMESTAMP;

-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS origin_timezone;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS span_multiple_days;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS origin_synced_at;
