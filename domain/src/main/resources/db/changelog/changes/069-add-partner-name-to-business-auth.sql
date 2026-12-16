-- liquibase formatted sql

-- changeset yeogong:069-add-partner-name-to-business-auth
-- comment: task.md 6-5 — BusinessAuthRequest.partnerName은 PortOne 파트너 등록에만 쓰이고 저장되지
--          않아, 창작자가 계좌를 수정하러 들어오면 기존 상호명을 보여줄 수 없었다(GET 응답에 없음).
--          바이트(50) 길이 제한은 애플리케이션(BusinessAuthService)에서 검증하므로 컬럼 길이는
--          한글 기준으로도 여유 있게 VARCHAR(200)으로 잡는다(Postgres VARCHAR(n)은 문자 수 기준이라
--          바이트 제한과 다르게 움직임 — 컬럼 길이로 바이트 제한을 강제하지 않는다).
ALTER TABLE business_auth ADD COLUMN IF NOT EXISTS partner_name VARCHAR(200);

-- rollback ALTER TABLE business_auth DROP COLUMN IF EXISTS partner_name;
