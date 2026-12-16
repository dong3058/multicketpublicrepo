-- liquibase formatted sql

-- changeset yeogong:058-fcm-token-become-ledger
-- comment: fcm_token이 "지금 누가/어느 os로 이 토큰을 갖고 있는가"를 답하는 테이블에서, 언제
--          (재)등록됐고 언제 소유자가 바뀌었는지만 남기는 순수 기록용 장부로 바뀐다. 그 질문의 정답은
--          이제 회원별 refresh 세션 리스트(Redis, RedisUserInfoService)로 옮겨갔다 — FCM 토큰이
--          "같은 기기/브라우저에 귀속"되는 특성을 반영해 세션(기기)마다 등록된 fcm 토큰을 함께
--          묶어두기 때문이다(docs/FCM_TOKEN_SESSION_DEV.md 참고). member_id/platform/deleted/latest
--          컬럼을 전부 걷어내고 token 유니크 + last_acquired_at/ownership_transferred_at만 남긴다.
--          token 유니크 제약을 걸기 전에, 구 설계(등록마다 무조건 insert)로 인해 쌓였을 수 있는
--          동일 token 중복 행을 id 최댓값만 남기고 정리한다.
DELETE FROM fcm_token a
    USING fcm_token b
WHERE a.token = b.token
  AND a.id < b.id;

ALTER TABLE fcm_token DROP CONSTRAINT IF EXISTS uq_fcm_token_member_platform;
DROP INDEX IF EXISTS uq_fcm_token_member_platform_latest;

ALTER TABLE fcm_token DROP COLUMN IF EXISTS member_id;
ALTER TABLE fcm_token DROP COLUMN IF EXISTS platform;
ALTER TABLE fcm_token DROP COLUMN IF EXISTS deleted;
ALTER TABLE fcm_token DROP COLUMN IF EXISTS latest;

ALTER TABLE fcm_token ADD COLUMN IF NOT EXISTS last_acquired_at TIMESTAMP;
ALTER TABLE fcm_token ADD COLUMN IF NOT EXISTS ownership_transferred_at TIMESTAMP;
ALTER TABLE fcm_token ADD CONSTRAINT uq_fcm_token_token UNIQUE (token);

-- rollback: member_id/platform 등 컬럼은 값 자체가 이미 지워진 뒤라 의미 있는 되돌리기가 불가능하다 —
-- rollback ALTER TABLE fcm_token DROP CONSTRAINT IF EXISTS uq_fcm_token_token;
-- rollback ALTER TABLE fcm_token DROP COLUMN IF EXISTS last_acquired_at;
-- rollback ALTER TABLE fcm_token DROP COLUMN IF EXISTS ownership_transferred_at;
