-- liquibase formatted sql

-- changeset yeogong:056-fcm-token-allow-multiple-per-os
-- comment: fcm_token의 (member_id, platform) 유니크 제약을 다시 풀어 회원+os 조합당 여러 행을
--          허용한다(task.md fcm-token 1번 — 055가 걸었던 uq_fcm_token_member_platform 철회). 대신
--          회원+os별로 "가장 최근에 등록된 행"을 가리키는 latest 컬럼을 추가하고, 그 컬럼에 대해
--          부분 유니크 인덱스를 걸어 회원+os당 latest=true 행이 항상 최대 1개만 존재하도록 DB
--          레벨에서 강제한다(동시 등록 경쟁 조건에서도 애플리케이션 로직만으로는 이 불변식이 깨질
--          수 있어, FcmRepositoryAdvance.saveFcmToken()의 "기존 latest를 내리고 새로 insert"
--          패턴 위에 안전망으로 얹는다 — Favorite 쪽과 동일하게 완전한 원자적 upsert 대신 DB 제약을
--          최후 방어선으로 쓰는 트레이드오프). 기존 행은 055에서 이미 회원+os당 1행만 남도록
--          정리됐으므로 전부 latest=true로 채워도 정합성이 깨지지 않는다.
ALTER TABLE fcm_token
    DROP CONSTRAINT IF EXISTS uq_fcm_token_member_platform;

ALTER TABLE fcm_token ADD COLUMN IF NOT EXISTS latest BOOLEAN NOT NULL DEFAULT true;

-- 회원+os당 latest=true 행은 항상 최대 1개 — 발송 조회(member_id + latest)가 타는 인덱스를 겸한다.
CREATE UNIQUE INDEX IF NOT EXISTS uq_fcm_token_member_platform_latest
    ON fcm_token (member_id, platform)
    WHERE latest = true;

-- rollback DROP INDEX IF EXISTS uq_fcm_token_member_platform_latest;
-- rollback ALTER TABLE fcm_token DROP COLUMN IF EXISTS latest;
-- rollback ALTER TABLE fcm_token ADD CONSTRAINT uq_fcm_token_member_platform UNIQUE (member_id, platform);
