-- liquibase formatted sql

-- changeset yeogong:088-add-version-to-settlement
-- comment: 정산 지급요청 결과 반영의 동시 수정 감지용 낙관적 락(@Version) 컬럼. 기존 row는 0으로 채우고,
--          SettlementJdbcRepository의 벌크 INSERT도 0을 명시하지만 다른 경로 대비로 DB 기본값 0을 둔다.
ALTER TABLE settlement ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS version;
