-- liquibase formatted sql

-- changeset yeogong:036-settlement-auto-batch
-- comment: 정산(Settlement)을 창작자 요청 방식에서 공연 형태별 자동 배치 생성 방식으로 전환한다.
--          ticket_date_id 연관관계 대신 그 시점의 enable_date 값을 스냅샷으로 남기고, performance_id를
--          연관관계로 직접 추가한다. settlement_status는 더 이상 쓰지 않아 제거하고(자동 생성 후 PortOne
--          전송은 MQ 컨슈머가 담당하며, portone_transfer_id의 null 여부로 처리 완료를 판단한다),
--          정산 사유를 기록하는 memo(총 성공금액/총 취소금액/수수료율/최종금액)를 추가한다.
ALTER TABLE settlement
    ADD COLUMN performance_id        BIGINT,
    ADD COLUMN enable_date           TIMESTAMP,
    ADD COLUMN total_success_amount  BIGINT,
    ADD COLUMN total_cancel_amount   BIGINT,
    ADD COLUMN fee_rate_percent      INTEGER,
    ADD COLUMN final_amount          BIGINT;

UPDATE settlement s
SET performance_id = td.performance_id,
    enable_date    = td.enable_date
FROM ticket_date td
WHERE s.ticket_date_id = td.id;

ALTER TABLE settlement
    ALTER COLUMN performance_id SET NOT NULL,
    ALTER COLUMN enable_date SET NOT NULL;

ALTER TABLE settlement
    ADD CONSTRAINT fk_settlement_performance FOREIGN KEY (performance_id) REFERENCES performance (id);

DROP INDEX IF EXISTS uq_settlement_ticket_date_active;

ALTER TABLE settlement
    DROP CONSTRAINT IF EXISTS fk_settlement_ticket_date;

ALTER TABLE settlement
    DROP COLUMN ticket_date_id,
    DROP COLUMN settlement_status;

ALTER TABLE settlement
    RENAME COLUMN requested_amount TO settlement_amount;

-- 같은 공연의 같은 회차(enable_date)는 정산이 한 번만 생성되어야 한다 — 배치의 NOT EXISTS 사전
-- 체크와 짝을 이루는 DB 레벨 가드.
CREATE UNIQUE INDEX uq_settlement_performance_enable_date ON settlement (performance_id, enable_date);

-- rollback DROP INDEX IF EXISTS uq_settlement_performance_enable_date;
-- rollback ALTER TABLE settlement RENAME COLUMN settlement_amount TO requested_amount;
-- rollback ALTER TABLE settlement ADD COLUMN ticket_date_id BIGINT;
-- rollback ALTER TABLE settlement ADD COLUMN settlement_status VARCHAR(20);
-- rollback UPDATE settlement SET settlement_status = 'REQUESTED';
-- rollback ALTER TABLE settlement ALTER COLUMN settlement_status SET NOT NULL;
-- rollback ALTER TABLE settlement ALTER COLUMN ticket_date_id SET NOT NULL;
-- rollback ALTER TABLE settlement ADD CONSTRAINT fk_settlement_ticket_date FOREIGN KEY (ticket_date_id) REFERENCES ticket_date (id);
-- rollback ALTER TABLE settlement DROP CONSTRAINT IF EXISTS fk_settlement_performance;
-- rollback ALTER TABLE settlement DROP COLUMN performance_id;
-- rollback ALTER TABLE settlement DROP COLUMN enable_date;
-- rollback ALTER TABLE settlement DROP COLUMN total_success_amount;
-- rollback ALTER TABLE settlement DROP COLUMN total_cancel_amount;
-- rollback ALTER TABLE settlement DROP COLUMN fee_rate_percent;
-- rollback ALTER TABLE settlement DROP COLUMN final_amount;
