-- liquibase formatted sql

-- changeset yeogong:072-notice-member-type-and-app-version
-- comment: task.md 공지 관련 추가 지시 1·2·3·4·6번을 위한 스키마 변경을 한 changeset으로 묶는다
--          (아직 어떤 환경에도 적용된 적 없는 마이그레이션들이라 별도 changeset으로 나눌 필요가 없음).
--          (1) notice.member_type 추가 — 기존 행은 전부 일반 사용자 대상이었으므로 AUDIENCE로 백필.
--          (2) app_version.version을 문자열이 아니라 숫자(NUMERIC(10,2))로 변경 — 등록마다 +0.01씩
--              증가시키는 계산을 문자열 파싱 없이 산술 연산으로 하기 위함.
--          (3) notice.app_version_id 추가 — notice가 AppVersion을 다:1(N:1)로 필수 참조. 기존 공고는
--              연결할 실제 버전이 없었으므로 플레이스홀더 AppVersion(IOS, 1.00)을 하나 만들어 전부
--              그 행을 가리키도록 백필한 뒤 NOT NULL 제약을 건다.
ALTER TABLE notice ADD COLUMN IF NOT EXISTS member_type VARCHAR(20) NOT NULL DEFAULT 'AUDIENCE';

ALTER TABLE app_version ALTER COLUMN version TYPE NUMERIC(10, 2) USING version::numeric;

INSERT INTO app_version (platform, version, applied_date, update_note, create_date, update_date)
VALUES ('IOS', 1.00, CURRENT_DATE, '072 마이그레이션 — 기존 공고 백필용 플레이스홀더 버전', now(), now());

ALTER TABLE notice ADD COLUMN IF NOT EXISTS app_version_id BIGINT;

UPDATE notice
SET app_version_id = (
    SELECT id FROM app_version
    WHERE update_note = '072 마이그레이션 — 기존 공고 백필용 플레이스홀더 버전'
)
WHERE app_version_id IS NULL;

ALTER TABLE notice ALTER COLUMN app_version_id SET NOT NULL;
ALTER TABLE notice ADD CONSTRAINT fk_notice_app_version FOREIGN KEY (app_version_id) REFERENCES app_version (id);

CREATE INDEX idx_notice_app_version_id ON notice (app_version_id);

-- rollback ALTER TABLE notice DROP CONSTRAINT IF EXISTS fk_notice_app_version;
-- rollback DROP INDEX IF EXISTS idx_notice_app_version_id;
-- rollback ALTER TABLE notice DROP COLUMN IF EXISTS app_version_id;
-- rollback DELETE FROM app_version WHERE update_note = '072 마이그레이션 — 기존 공고 백필용 플레이스홀더 버전';
-- rollback ALTER TABLE app_version ALTER COLUMN version TYPE VARCHAR(50) USING version::text;
-- rollback ALTER TABLE notice DROP COLUMN IF EXISTS member_type;
