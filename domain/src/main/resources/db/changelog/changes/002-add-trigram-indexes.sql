-- liquibase formatted sql

-- changeset dev:002-add-trigram-indexes dbms:postgresql
-- performance(한국어) / oversea_performance(영문) 모두 pg_trgm 사용 (pg_bigm 미사용 환경 호환)

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- performance: trigram
CREATE INDEX IF NOT EXISTS idx_performance_title_trgm
    ON performance USING GIN (title gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_performance_venue_name_trgm
    ON performance USING GIN (venue_name gin_trgm_ops);

-- oversea_performance: trigram (영문 부분 일치에 최적)
CREATE INDEX IF NOT EXISTS idx_oversea_performance_name_trgm
    ON oversea_performance USING GIN (name gin_trgm_ops);

-- rollback DROP INDEX IF EXISTS idx_oversea_performance_name_trgm; DROP INDEX IF EXISTS idx_performance_venue_name_trgm; DROP INDEX IF EXISTS idx_performance_title_trgm;
