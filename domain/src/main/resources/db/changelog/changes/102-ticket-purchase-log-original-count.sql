-- liquibase formatted sql

-- changeset yeogong:102-ticket-purchase-log-original-count
-- comment: KOPIS 데이터 송신(kopisrest) — 취소 시 TicketPurChaseLog.count가 0으로 리셋돼(재고 복원
--          처리) 취소일 추출 시점엔 원래 매수를 알 수 없는 문제를 해결하기 위해, 절대 바뀌지 않는
--          스냅샷 컬럼 original_count를 추가한다. 기존 count 컬럼이나 그 값을 읽는 기존 로직(재고
--          복원, 매출 통계)은 전혀 건드리지 않는 순수 추가다. 기존 row는 지금 시점 count 값으로
--          백필한다 — 이미 취소된 과거 주문은 count가 이미 0이라 백필값도 0이 되지만, 이 컬럼은
--          이번에 추가되는 kopisrest 기능(앞으로의 데이터만 처리)에서만 쓰여 과거 데이터 정확도는
--          무관하다.
--          테이블명은 엔티티(TicketPurChaseLog)의 JPA 기본 규칙 그대로 ticket_pur_chase_log다(001-baseline).
ALTER TABLE ticket_pur_chase_log ADD COLUMN IF NOT EXISTS original_count BIGINT;
UPDATE ticket_pur_chase_log SET original_count = count WHERE original_count IS NULL;

-- rollback ALTER TABLE ticket_pur_chase_log DROP COLUMN IF EXISTS original_count;
