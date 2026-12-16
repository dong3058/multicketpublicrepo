-- liquibase formatted sql

-- changeset yeogong:055-unique-fcm-token-per-member-platform
-- comment: fcm_token을 회원(member_id)+os(platform) 조합당 1행만 유지하도록 강제한다. 이전까지는
--          토큰 등록 시마다 무조건 insert했기 때문에 같은 회원+os로 중복 행이 쌓여 있을 수 있다 —
--          제약 추가 전에 (member_id, platform)별로 가장 최근 행(id 최대)만 남기고 나머지를 정리한다.
DELETE FROM fcm_token a
    USING fcm_token b
WHERE a.member_id = b.member_id
  AND a.platform = b.platform
  AND a.id < b.id;

ALTER TABLE fcm_token
    ADD CONSTRAINT uq_fcm_token_member_platform UNIQUE (member_id, platform);

-- rollback ALTER TABLE fcm_token DROP CONSTRAINT IF EXISTS uq_fcm_token_member_platform;
