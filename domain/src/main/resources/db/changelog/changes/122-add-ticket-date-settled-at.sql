-- liquibase formatted sql

-- changeset yeogong:122-add-ticket-date-settled-at
-- comment: 회차 정산 완료 시각. 정산 생성 배치는 지난 회차 중 이 값이 비어 있는 회차만 고른다(시즌 종료를 기다리지 않고
--          회차 단위로 정산). 이미 지났고 정산할 주문이 남지 않은 회차(판매가 없었거나 이미 정산된 회차)는 정산 완료로
--          채워, 배치가 다시 집계하지 않게 한다. 부분 인덱스는 배치의 "지났고 정산 전" 조건만 받친다.
ALTER TABLE ticket_date ADD COLUMN IF NOT EXISTS settled_at TIMESTAMP;

UPDATE ticket_date td SET settled_at = now()
WHERE td.enable_date <= now()
  AND td.settled_at IS NULL
  AND NOT EXISTS (
      SELECT 1 FROM orders o
      WHERE o.ticket_date_id = td.id
        AND o.ticket_order_status IN ('SUCCESS', 'CANCEL')
        AND NOT EXISTS (
            SELECT 1 FROM settlement st
            WHERE st.performance_id = o.performance_id AND st.enable_date = o.enable_date
        )
  );

CREATE INDEX IF NOT EXISTS idx_ticket_date_unsettled ON ticket_date (enable_date) WHERE settled_at IS NULL;

-- rollback DROP INDEX IF EXISTS idx_ticket_date_unsettled; ALTER TABLE ticket_date DROP COLUMN IF EXISTS settled_at;
