-- liquibase formatted sql

-- changeset dev:038-drop-business-auth-account-holder-name
-- comment: business_auth.account_holder_name을 제거한다. 이 값은 항상 본인인증된
--          member.name과 동일하게만 채워졌다(BusinessAuthService.requireVerifiedName) — 별도
--          컬럼으로 중복 저장할 이유가 없고, 실명이 바뀌어도 이 컬럼은 재제출 전까지 낡은 값으로
--          남는 문제가 있었다. 이제 API 응답(BusinessAuthSummary)은 member.name을 그대로 사용한다.
ALTER TABLE business_auth
    DROP COLUMN IF EXISTS account_holder_name;

-- rollback ALTER TABLE business_auth ADD COLUMN IF NOT EXISTS account_holder_name VARCHAR(100);
