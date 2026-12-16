-- liquibase formatted sql

-- changeset dev:033-business-auth-account-holder-name
-- comment: business_auth에서 어디서도 쓰이지 않던 admin_checked 컬럼을 제거하고, 계좌 인증 단계
--          (PlatformPartnerClientService.verifyAccountHolder)에서 쓰는 예금주명(account_holder_name)을
--          추가한다. 기존 행은 예금주명 데이터가 없어 NOT NULL로 강제하지 않는다 — 신규 제출은
--          MemberService.submitBusinessAuth가 항상 채워 넣는다.
ALTER TABLE business_auth
    DROP COLUMN IF EXISTS admin_checked,
    ADD COLUMN IF NOT EXISTS account_holder_name VARCHAR(100);

-- rollback ALTER TABLE business_auth DROP COLUMN IF EXISTS account_holder_name, ADD COLUMN IF NOT EXISTS admin_checked BOOLEAN NOT NULL DEFAULT FALSE;
