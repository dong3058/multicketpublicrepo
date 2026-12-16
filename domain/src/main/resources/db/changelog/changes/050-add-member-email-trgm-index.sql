-- liquibase formatted sql

-- changeset yeogong:050-add-member-email-trgm-index dbms:postgresql
-- comment: member.email에 대한 LIKE '%keyword%' 부분 일치 검색(정산 목록 조회의 keyword 필터 등,
--          SettlementListRequest.keyword가 email까지 검색하도록 확장됨 — task.md 5번)이
--          시퀀셜 스캔으로 떨어지지 않도록 pg_trgm GIN 인덱스를 추가한다.
--          pg_trgm extension은 002-add-trigram-indexes.sql에서 이미 생성되지만, 이 changeset만
--          단독으로 재적용되는 환경(예: 부분 restore)에서도 안전하도록 IF NOT EXISTS로 다시 선언한다.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_member_email_trgm
    ON member USING GIN (email gin_trgm_ops);

-- rollback DROP INDEX IF EXISTS idx_member_email_trgm;
