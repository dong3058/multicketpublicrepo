-- liquibase formatted sql

-- changeset yeogong:103-kopis-outbound-item-ticket-innb
-- comment: KOPIS 데이터 송신(kopisrest) — ticketList 추출 재시도 시 KopisOutboundItem 중복 INSERT
--          가능 문제를 해결하기 위해 ticket_innb/event_type 컬럼을 추가하고 (gubun,
--          target_date, ticket_innb, event_type) 유니크 제약을 건다. event_type("1" 예매/"2" 취소)
--          까지 키에 넣는 이유는, 같은 영업일에 예매와 취소가 둘 다 일어난 주문은 같은 티켓이 같은
--          날짜에 같은 ticket_innb로 두 행(예매 1건 + 취소 1건)이 정상적으로 들어가기 때문이다 —
--          event_type 없이 (gubun, target_date, ticket_innb)만 유니크로 걸면 이 정상 케이스까지
--          충돌한다. DAILY_SUM/MONTHLY_SUM 행은 둘 다 항상 NULL인데, Postgres UNIQUE 제약은
--          NULL끼리 서로 다른 값으로 취급해 충돌하지 않으므로 문제 없다. 주된 방어선은 Reader
--          쿼리의 NOT EXISTS 필터(재시작 시 이미 처리된 주문을 애초에 다시 안 뽑음)이고, 이 제약은
--          그 필터를 우회하는 예기치 못한 경로에 대한 2차 방어선이다.
-- validCheckSum: 9:fbd9c8c9191415c544618046f1c1a035
ALTER TABLE kopis_outbound_item ADD COLUMN IF NOT EXISTS ticket_innb VARCHAR(50);
ALTER TABLE kopis_outbound_item ADD COLUMN IF NOT EXISTS event_type VARCHAR(1);
ALTER TABLE kopis_outbound_item ADD CONSTRAINT uq_kopis_outbound_item_ticket_innb
    UNIQUE (gubun, target_date, ticket_innb, event_type);

-- rollback ALTER TABLE kopis_outbound_item DROP CONSTRAINT IF EXISTS uq_kopis_outbound_item_ticket_innb;
-- rollback ALTER TABLE kopis_outbound_item DROP COLUMN IF EXISTS event_type;
-- rollback ALTER TABLE kopis_outbound_item DROP COLUMN IF EXISTS ticket_innb;
