-- liquibase formatted sql

-- changeset yeogong:073-settlement-inicis-payreq-and-pg-fee
-- comment: (1) 정산 수기이체를 PortOne에서 KG이니시스 "지급요청"(POST /rest/api/openmall/payreq)으로
--          완전히 교체하면서(task.md 1번/3번), 더 이상 PortOne 전용 개념이 아닌 portone_transfer_id
--          컬럼명을 transfer_id로 바꾼다. (2) PG(결제대행) 수수료를 최종 정산금액 계산에 반영하기
--          위해 pg_fee_rate_percent 컬럼을 추가한다(task.md 2번) — 기존 행은 PG 수수료 없이 계산됐던
--          값을 그대로 보존하기 위해 기본값 0으로 채운다.
ALTER TABLE settlement RENAME COLUMN portone_transfer_id TO transfer_id;
ALTER TABLE settlement ADD COLUMN pg_fee_rate_percent INTEGER NOT NULL DEFAULT 0;

-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS pg_fee_rate_percent;
-- rollback ALTER TABLE settlement RENAME COLUMN transfer_id TO portone_transfer_id;
