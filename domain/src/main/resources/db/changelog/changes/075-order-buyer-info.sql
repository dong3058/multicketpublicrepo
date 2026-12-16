-- liquibase formatted sql

-- changeset dong3058:075-order-buyer-info
-- comment: orders에 예매자(실제 관람자) 정보 컬럼 추가 — 결제하는 member 본인과 구분되는 값이다
--          (task.md "예매자 정보를 요청에 담을 자리가 없습니다"). buyer_phone_number는 member.phone_number와
--          동일하게 PhoneNumberConverter로 암호화 저장되므로 VARCHAR(100)로 맞춘다. 기본값 없이 NULL
--          허용으로 만들어, 이 컬럼이 생기기 전에 이미 생성된 과거 주문은 값이 없는 채로 남는다 —
--          Order.resolveBuyerName()/resolveBuyerBirthDate()/resolveBuyerEmail()/resolveBuyerPhoneNumber()가
--          그 경우에만 결제한 member 본인 정보로 대체한다.

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS buyer_name         VARCHAR(100),
    ADD COLUMN IF NOT EXISTS buyer_birth_date   DATE,
    ADD COLUMN IF NOT EXISTS buyer_email        VARCHAR(255),
    ADD COLUMN IF NOT EXISTS buyer_phone_number VARCHAR(100);

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS buyer_name, DROP COLUMN IF EXISTS buyer_birth_date, DROP COLUMN IF EXISTS buyer_email, DROP COLUMN IF EXISTS buyer_phone_number;
