-- liquibase formatted sql

-- changeset yeogong:029-add-member-login-type-provider-id-index
-- comment: OAuth2 로그인 1차 회원 조회(loginType+providerId)가 이메일 조회보다 먼저 실행되도록 바뀌면서
--          생긴 새 조회 패턴을 위한 인덱스. provider_id는 provider마다 별개 채번이라 loginType과 묶어야
--          동일 계정을 정확히 식별한다(단일 컬럼 인덱스로는 부족).
CREATE INDEX IF NOT EXISTS idx_member_login_type_provider_id
    ON member (login_type, provider_id);

-- rollback DROP INDEX IF EXISTS idx_member_login_type_provider_id;
