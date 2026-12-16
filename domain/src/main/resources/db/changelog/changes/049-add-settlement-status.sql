-- liquibase formatted sql

-- changeset yeogong:049-add-settlement-status
-- comment: settlement 테이블에 정산 처리 상태(status: PENDING/SUCCESS/FAIL)와 SUCCESS 전이 시각
--          (success_at)을 추가한다. 기존 행은 portone_transfer_id 존재 여부로 상태를 역산해
--          백필한다 — 이미 PortOne 이체가 완료된 건은 SUCCESS(success_at은 update_date로 근사),
--          아직 이체되지 않은 건은 PENDING으로 채운다.
ALTER TABLE settlement
    ADD COLUMN status     VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN success_at TIMESTAMP;

UPDATE settlement
   SET status = 'SUCCESS', success_at = update_date
 WHERE portone_transfer_id IS NOT NULL;

CREATE INDEX idx_settlement_status ON settlement (status);

-- rollback DROP INDEX IF EXISTS idx_settlement_status;
-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS success_at;
-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS status;
