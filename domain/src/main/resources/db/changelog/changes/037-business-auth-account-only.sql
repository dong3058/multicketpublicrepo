-- liquibase formatted sql

-- changeset dev:037-business-auth-account-only
-- comment: creator 계좌 인증 전환에 필요한 스키마 변경을 한 changeset으로 모은다.
--          (1) business_auth: 사업자 인증(국세청 진위확인)을 폐지하고 계좌 인증(PortOne NonWhtPayer
--              파트너 등록)만 남기면서 사업자등록 관련 컬럼(business_no/start_dt/p_nm)과 그 유니크
--              제약을 제거한다. 남는 필드(account_holder_name/account_number/bank_code)만으로
--              creator당 1건(1:1)이 강제된다 — 애플리케이션 레벨 검증(BusinessAuthService)에서 memberId
--              중복만 확인하면 충분하다.
--          (2) member.name: 본인인증(PortOne)에서 검증된 실명을 저장한다. 닉네임(nick_name, 자기신고)과
--              별개이며, 계좌 인증(BusinessAuthService)이 예금주명으로 그대로 사용한다. 기존 행은
--              본인인증을 다시 거치기 전까지 값이 없으므로 NOT NULL로 강제하지 않는다.
--          (3) member.business_auth_completed: creator 계좌/파트너 인증(BusinessAuthService#submit)
--              완료 여부 플래그. 기존 authCheck(개인 본인인증 게이트)와는 별개이며, 단순 완료 표시라
--              기존 행에 대한 별도 백필은 하지 않는다.
ALTER TABLE business_auth
    DROP CONSTRAINT IF EXISTS uq_business_auth_business_no,
    DROP COLUMN IF EXISTS business_no,
    DROP COLUMN IF EXISTS start_dt,
    DROP COLUMN IF EXISTS p_nm;

ALTER TABLE member
    ADD COLUMN IF NOT EXISTS name VARCHAR(100),
    ADD COLUMN IF NOT EXISTS business_auth_completed BOOLEAN NOT NULL DEFAULT FALSE;

-- rollback ALTER TABLE business_auth ADD COLUMN IF NOT EXISTS business_no VARCHAR(10), ADD COLUMN IF NOT EXISTS start_dt VARCHAR(8), ADD COLUMN IF NOT EXISTS p_nm VARCHAR(100);
-- rollback ALTER TABLE member DROP COLUMN IF EXISTS name, DROP COLUMN IF EXISTS business_auth_completed;
