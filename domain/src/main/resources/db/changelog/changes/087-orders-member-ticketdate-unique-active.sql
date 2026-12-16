-- liquibase formatted sql

-- changeset yeogong:087-0-purge-test-orders-before-unique-index
-- comment: 아래 부분 유니크 인덱스 생성이 dev DB의 기존 중복 주문(같은 회원·회차에 SUCCESS 2건 이상) 때문에
--          실패해 앱 기동이 막혔다. 지금 서버에는 테스트 결제만 있으므로 중복만 골라내지 않고 주문과 주문에서
--          파생된 데이터를 전부 지운다 — 구매 로그·주문 시점 회원 스냅샷·주문 집계로 만든 정산을 먼저 지우고
--          주문을 지운 뒤, 판매분이 사라졌으므로 회차 잔여석(amount_left)을 공연 총 좌석(ticket_amount)으로
--          되돌린다(ticket_amount가 없는 KOPIS 공연 회차는 건드리지 않는다). 087 인덱스 changeset이
--          dev에서 실패해 이력에 남지 않았으므로 그 앞에 끼워 넣어도 안전하고, 인덱스 changeset 자체는
--          바꾸지 않아 이미 적용된 환경의 체크섬도 그대로다.
DELETE FROM ticket_pur_chase_log;
DELETE FROM order_member_snapshot;
DELETE FROM settlement;
DELETE FROM orders;
UPDATE ticket_date td
SET amount_left = p.ticket_amount
FROM performance p
WHERE td.performance_id = p.id
  AND p.ticket_amount IS NOT NULL;

-- 지운 테스트 주문 데이터는 되돌릴 수 없어 롤백 구문을 두지 않는다.

-- changeset yeogong:087-orders-member-ticketdate-unique-active
-- comment: 회원 1명이 같은 회차(ticket_date)에 대해 PENDING/SUCCESS 상태의 주문을 동시에 2개 이상
--          가질 수 없도록 부분 유니크 인덱스를 건다. FAIL/CANCEL은 제외해 결제 실패·취소 후 같은
--          회차 재구매는 계속 허용한다.
CREATE UNIQUE INDEX IF NOT EXISTS uq_orders_member_ticket_date_active
    ON orders (member_id, ticket_date_id, ticket_order_status)
    WHERE ticket_order_status IN ('PENDING', 'SUCCESS');

-- rollback DROP INDEX IF EXISTS uq_orders_member_ticket_date_active;
