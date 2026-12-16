-- liquibase formatted sql

-- changeset yeogong:108-add-orders-payment-key-unique-and-event-time-indexes dbms:postgresql
-- preconditions onFail:HALT onError:HALT
-- precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM (SELECT payment_key FROM orders WHERE payment_key IS NOT NULL GROUP BY payment_key HAVING COUNT(*) > 1) dup
-- comment: orders 조회 인덱스 3개.
--          - payment_key UNIQUE: PortOne 웹훅·결제 확인이 payment_key로 주문을 찾는데(OrderRepository.
--            findOrderIdByPaymentKey 등) 인덱스가 없어 매번 orders 전체를 읽었다. PaymentIdGenerator가 주문마다
--            새로 만드는 값이라 원래 겹치면 안 되므로 일반 인덱스 대신 UNIQUE로 걸어 중복도 함께 막는다. 이미 중복이
--            있으면 생성이 실패하므로 precondition으로 확인하고, 있으면 기동을 멈춘다(HALT) — 사람이 보고 정리한다.
--          - paid_at / cancel_at 부분 인덱스: KOPIS 송신 배치(kopisrest)의 대상 판정이 "결제 시각이 구간 안 OR 취소
--            시각이 구간 안"이라(KopisOrderQueryRepositoryImpl.getOrderIdRange/getAggregates, KopisDailyBatchConfig의
--            ticketList Reader) 두 인덱스를 OR로 합쳐 그날(월별은 그달) 주문만 읽게 한다. 인덱스가 없을 땐 매일
--            orders 전체를 여러 번(주문 범위 1회 + 집계 파티션 4회) 읽었다. 결제대기·실패 주문은 두 시각이 모두 비어
--            있어 부분 인덱스(IS NOT NULL)로 빼 크기와 주문 생성 시 쓰기 부담을 줄인다. 식 인덱스 하나로 합치면
--            (예: COALESCE(cancel_at, paid_at)) 같은 날 결제 후 다음날 취소한 주문의 결제일 쪽을 놓쳐 두 개로 둔다.
CREATE UNIQUE INDEX IF NOT EXISTS uq_orders_payment_key ON orders (payment_key);

CREATE INDEX IF NOT EXISTS idx_orders_paid_at ON orders (paid_at) WHERE paid_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_orders_cancel_at ON orders (cancel_at) WHERE cancel_at IS NOT NULL;

-- rollback DROP INDEX IF EXISTS idx_orders_cancel_at;
-- rollback DROP INDEX IF EXISTS idx_orders_paid_at;
-- rollback DROP INDEX IF EXISTS uq_orders_payment_key;
