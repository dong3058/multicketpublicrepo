-- liquibase formatted sql

-- changeset yeogong:052-add-app-version-table
-- comment: 플랫폼별(IOS/ANDROID) 앱 버전 이력 테이블 추가. append-only — 등록만 하며 수정/삭제하지
--          않는다. "현재 버전"은 플랫폼별로 applied_date가 가장 최근인 행이다 (task.md 5~6번).
CREATE TABLE app_version (
    id           BIGSERIAL    PRIMARY KEY,
    platform     VARCHAR(20)  NOT NULL,
    version      VARCHAR(50)  NOT NULL,
    applied_date DATE         NOT NULL,
    update_note  TEXT,
    create_date  TIMESTAMP,
    update_date  TIMESTAMP
);

CREATE INDEX idx_app_version_platform_applied_date ON app_version (platform, applied_date DESC, id DESC);

-- rollback DROP TABLE IF EXISTS app_version;
