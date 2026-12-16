-- liquibase formatted sql

-- changeset yeogong:123-settlement-unique-by-ticket-date
-- comment: 정산 row를 (공연, 회차 일시)가 아니라 (공연, 회차 id) 단위로 만든다. 같은 공연에 같은 일시 회차가 여러 개일 수
--          있어 일시 키로는 회차마다 정산을 따로 둘 수 없었다. enable_date는 표시용 스냅샷으로 남긴다. 운영된 정산
--          데이터가 없어 백필하지 않는다. FK는 걸지 않는다 — 연동 테스트용 정산(SettlementTestSupportService)은
--          실제 회차 없이 만든다.
ALTER TABLE settlement ADD COLUMN IF NOT EXISTS ticket_date_id BIGINT NOT NULL;

DROP INDEX IF EXISTS uq_settlement_performance_enable_date;

CREATE UNIQUE INDEX IF NOT EXISTS uq_settlement_performance_ticket_date ON settlement (performance_id, ticket_date_id);

-- rollback DROP INDEX IF EXISTS uq_settlement_performance_ticket_date; CREATE UNIQUE INDEX IF NOT EXISTS uq_settlement_performance_enable_date ON settlement (performance_id, enable_date); ALTER TABLE settlement DROP COLUMN IF EXISTS ticket_date_id;
