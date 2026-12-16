-- liquibase formatted sql

-- changeset dev:034-business-auth-account-info
-- comment: business_auth를 creator의 사업/계좌 정보를 통합해서 갖는 엔티티로 확장 — 이미 저장 중인
--          account_holder_name에 이어 account_number/bank_code도 함께 저장한다. 기존 행은 데이터가
--          없어 NOT NULL로 강제하지 않는다 — 신규 제출/수정은 MemberService가 항상 채워 넣는다.
ALTER TABLE business_auth
    ADD COLUMN IF NOT EXISTS account_number VARCHAR(50),
    ADD COLUMN IF NOT EXISTS bank_code VARCHAR(30);

-- rollback ALTER TABLE business_auth DROP COLUMN IF EXISTS account_number, DROP COLUMN IF EXISTS bank_code;
