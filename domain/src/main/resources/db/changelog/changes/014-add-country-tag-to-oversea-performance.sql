-- liquibase formatted sql

-- changeset dev:014-add-country-tag-to-oversea-performance
-- comment: oversea_performance에 country_tag 컬럼 추가 및 기존 country 값 기반으로 데이터 이관
--          매핑 규칙: US→US / GB→GB / EU_COUNTRIES(DE·IE·DK·BE·PL·CZ·AT)→EU / 나머지→ETC

-- ── 1. 컬럼 추가 ──────────────────────────────────────────────────────────────
ALTER TABLE oversea_performance
    ADD COLUMN IF NOT EXISTS country_tag VARCHAR(20);

-- ── 2. 기존 데이터 이관 ───────────────────────────────────────────────────────
UPDATE oversea_performance
SET country_tag = CASE country
    -- US
    WHEN 'US' THEN 'US'
    -- GB
    WHEN 'GB' THEN 'GB'
    -- EU_COUNTRIES (CountryCode.EU_COUNTRIES = DE·IE·DK·BE·PL·CZ·AT)
    WHEN 'DE' THEN 'EU'
    WHEN 'IE' THEN 'EU'
    WHEN 'DK' THEN 'EU'
    WHEN 'BE' THEN 'EU'
    WHEN 'PL' THEN 'EU'
    WHEN 'CZ' THEN 'EU'
    WHEN 'AT' THEN 'EU'
    -- 그 외 모든 국가 (AU·CA·JP·KR·FR·IT·ES·NL·PT·MX 등)
    ELSE 'ETC'
END
WHERE country IS NOT NULL;

-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS country_tag;
