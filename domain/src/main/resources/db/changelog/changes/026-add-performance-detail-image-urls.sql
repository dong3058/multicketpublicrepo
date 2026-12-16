-- liquibase formatted sql

-- changeset dev:026-add-performance-detail-image-urls
-- comment: performance 테이블에 상세페이지 이미지 URL 목록(최대 3장) 컬럼 추가
ALTER TABLE performance
    ADD COLUMN IF NOT EXISTS detail_image_urls TEXT[] NOT NULL DEFAULT '{}';

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS detail_image_urls;
