-- liquibase formatted sql

-- changeset yeogong:104-add-reservation-channel-to-orders
-- comment: KOPIS 데이터 송신(kopisrest) — ticketList 예매/취소방식(ntssMthdCode)을 웹 고정값 대신 실제
--          예매 경로로 보내기 위해 주문에 예매 경로(WEB/MOBILE)를 기록한다. 기존 주문은 NULL로 남고
--          KOPIS 전송 시 99(기타)로 처리된다.
ALTER TABLE orders ADD COLUMN IF NOT EXISTS reservation_channel VARCHAR(10);

-- rollback ALTER TABLE orders DROP COLUMN IF EXISTS reservation_channel;
