-- liquibase formatted sql

-- changeset yeogong:019-add-region-to-performance
-- comment: performance 테이블에 통합 지역(region) 컬럼 추가 및 기존 area 값 기반 백필
ALTER TABLE performance
    ADD COLUMN IF NOT EXISTS region VARCHAR(20);

UPDATE performance
SET region = CASE area
    WHEN '서울특별시' THEN '수도권'
    WHEN '인천광역시' THEN '수도권'
    WHEN '경기도' THEN '수도권'
    WHEN '대전광역시' THEN '충청권'
    WHEN '세종특별자치시' THEN '충청권'
    WHEN '충청북도' THEN '충청권'
    WHEN '충청남도' THEN '충청권'
    WHEN '부산광역시' THEN '영남권'
    WHEN '대구광역시' THEN '영남권'
    WHEN '울산광역시' THEN '영남권'
    WHEN '경상북도' THEN '영남권'
    WHEN '경상남도' THEN '영남권'
    WHEN '광주광역시' THEN '호남권'
    WHEN '전북특별자치도' THEN '호남권'
    WHEN '전라남도' THEN '호남권'
    WHEN '강원특별자치도' THEN '강원'
    WHEN '제주특별자치도' THEN '제주'
    WHEN '대학로' THEN '대학로'
    ELSE '기타'
END
WHERE region IS NULL;

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS region;
