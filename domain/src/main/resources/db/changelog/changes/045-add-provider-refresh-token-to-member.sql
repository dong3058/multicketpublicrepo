-- liquibase formatted sql

-- changeset dev:045-add-provider-refresh-token-to-member
-- comment: member.provider_refresh_token 컬럼 추가 — OAuth provider(구글/카카오/네이버/애플)가 내려주는
--          refresh_token을 OAuthRefreshTokenConverter(AES-256-GCM, phone_number/account_number와
--          동일 패턴)로 암호화해 저장한다. 암호문은 IV+ciphertext+GCM_TAG를 Base64로 담아 길이가
--          가변적이므로(003/035와 달리) 처음부터 TEXT로 잡아 향후 컬럼 확장 마이그레이션을 피한다.
--          Member.updateProviderRefreshToken()이 null/blank를 무시하는 조건부 갱신만 허용한다.

ALTER TABLE member
    ADD COLUMN IF NOT EXISTS provider_refresh_token TEXT;

-- rollback ALTER TABLE member DROP COLUMN IF EXISTS provider_refresh_token;
