-- liquibase formatted sql

-- changeset dong3058:078-app-version-semver
-- comment: task.md "appversion의 version을 semver를 준수해서 로직을 작성한다 ... version값은
--          유일하게 만든다 ... 단 string값이 아닌 숫자값 기반으로 처리한다" — app_version.version
--          (NUMERIC(10,2), 등록마다 +0.01 자동 증가하던 방식)을 관리자가 직접 입력하는 semver
--          (MAJOR.MINOR.PATCH)로 교체하고, 각 자리를 정수 컬럼 3개로 나눠 저장한다. 기존 값(예:
--          1.42)은 실제 semver 규칙에 따라 등록된 적이 없어 완전히 정확한 대응은 불가능하므로,
--          정수부를 major, 소수 두 자리를 minor로, patch는 0으로 기계적으로 백필한다(유일성 제약을
--          거는 데는 지장이 없다).
ALTER TABLE app_version ADD COLUMN IF NOT EXISTS version_major INT;
ALTER TABLE app_version ADD COLUMN IF NOT EXISTS version_minor INT;
ALTER TABLE app_version ADD COLUMN IF NOT EXISTS version_patch INT;

UPDATE app_version
SET version_major = FLOOR(version)::INT,
    version_minor = ROUND((version - FLOOR(version)) * 100)::INT,
    version_patch = 0
WHERE version_major IS NULL;

ALTER TABLE app_version ALTER COLUMN version_major SET NOT NULL;
ALTER TABLE app_version ALTER COLUMN version_minor SET NOT NULL;
ALTER TABLE app_version ALTER COLUMN version_patch SET NOT NULL;

ALTER TABLE app_version DROP COLUMN version;

ALTER TABLE app_version
    ADD CONSTRAINT uq_app_version_platform_semver UNIQUE (platform, version_major, version_minor, version_patch);

-- rollback ALTER TABLE app_version DROP CONSTRAINT IF EXISTS uq_app_version_platform_semver;
-- rollback ALTER TABLE app_version ADD COLUMN version NUMERIC(10, 2);
-- rollback UPDATE app_version SET version = version_major + version_minor / 100.0;
-- rollback ALTER TABLE app_version ALTER COLUMN version SET NOT NULL;
-- rollback ALTER TABLE app_version DROP COLUMN IF EXISTS version_major;
-- rollback ALTER TABLE app_version DROP COLUMN IF EXISTS version_minor;
-- rollback ALTER TABLE app_version DROP COLUMN IF EXISTS version_patch;
