-- liquibase formatted sql

-- changeset yeogong:096-ticket-link-to-array dbms:postgresql
-- comment: 예매처 링크를 단일 문자열(ticket_link)에서 배열(ticket_links text[])로 바꾼다. KOPIS 상세는 예매처를
--          여러 곳 내려주는데 지금까지는 첫 번째만 저장했다.
--          1) 창작자 공연: 기존 링크를 원소 1개짜리 배열로 옮긴다(없으면 빈 배열).
--          2) KOPIS 공연: 종료 여부와 관계없이 전부 NULL로 둔다 — 앱 기동 시 KopisTicketLinkBackfillRunner가
--             KOPIS 상세 조회로 예매처 전체를 정해진 순서대로 채운다.
ALTER TABLE performance ADD COLUMN ticket_links TEXT[];

UPDATE performance
SET ticket_links = CASE
        WHEN ticket_link IS NULL OR btrim(ticket_link) = '' THEN '{}'::TEXT[]
        ELSE ARRAY[btrim(ticket_link)]
    END
WHERE kopis_id IS NULL;

ALTER TABLE performance DROP COLUMN ticket_link;

-- rollback ALTER TABLE performance ADD COLUMN ticket_link VARCHAR(255);
-- rollback UPDATE performance SET ticket_link = ticket_links[1];
-- rollback ALTER TABLE performance DROP COLUMN ticket_links;
