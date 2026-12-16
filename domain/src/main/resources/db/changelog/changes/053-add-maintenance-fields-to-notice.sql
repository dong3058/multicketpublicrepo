-- liquibase formatted sql

-- changeset yeogong:053-add-maintenance-fields-to-notice
-- comment: 점검(서비스 점검) 시간표를 별도 테이블 없이 MAINTENANCE 타입 notice 자신의 필드로
--          표현한다. notice에 maintenance_start_date(점검 시작) 컬럼을 추가하고(점검 종료는 기존
--          expire_date를 재사용), expire_date를 모든 타입 공통 필수로 바꾼다
--          (task.md 7~10번, 공지 관련 추가 지시 4·5번). 이 브랜치에서 한때 별도 maintenance
--          테이블을 만드는 changeset이 있었으나 실제 배포된 적이 없어 changeset 자체를 없애고
--          이 파일로 대체했다 — 별도의 DROP TABLE이 필요 없다.
ALTER TABLE notice ADD COLUMN IF NOT EXISTS maintenance_start_date TIMESTAMP;

-- 기존 행(취소환불규정/정산안내 등, expire_date 없이 운영되던 타입)은 "만료 없음"에 해당하는
-- 먼 미래 날짜로 일괄 채운 뒤 NOT NULL 제약을 건다.
UPDATE notice SET expire_date = '2099-12-31 23:59:59' WHERE expire_date IS NULL;
ALTER TABLE notice ALTER COLUMN expire_date SET NOT NULL;

-- rollback ALTER TABLE notice ALTER COLUMN expire_date DROP NOT NULL;
-- rollback ALTER TABLE notice DROP COLUMN IF EXISTS maintenance_start_date;
