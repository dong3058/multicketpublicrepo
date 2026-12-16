-- liquibase formatted sql

-- changeset dong3058:074-order-discount-amount
-- comment: orders.discount_amount 컬럼 추가 — 주문 생성 시점에 실제 계산된 할인 금액(정가 - 할인적용 후
--          금액)을 정확히 기록한다(Order.recordDiscountAmount). 기본값을 두지 않고 NULL 허용으로 만들어,
--          이 컬럼이 생기기 전에 이미 생성된 과거 주문은 값이 없는 채로 남는다 — Order.resolveDiscountAmount()가
--          그 경우에만 기존 역산 로직(estimateDiscountAmount)으로 대체한다.

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS discount_amount BIGINT;

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS discount_amount;
