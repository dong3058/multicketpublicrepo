-- liquibase formatted sql

-- changeset yeogong:051-add-notice-title-writer-update-policy-target-platform
-- comment: 공고(Notice)에 제목/작성자/업데이트 강제·권장 플래그를 추가하고, 업데이트·점검 공고의
--          대상 플랫폼(IOS/ANDROID/ALL)을 담을 자식 테이블을 추가한다 (task.md 1~4번).
ALTER TABLE notice ADD COLUMN IF NOT EXISTS title VARCHAR(200) NOT NULL DEFAULT '공지';
ALTER TABLE notice ADD COLUMN IF NOT EXISTS writer_id BIGINT;
ALTER TABLE notice ADD COLUMN IF NOT EXISTS update_policy VARCHAR(20);
ALTER TABLE notice ADD CONSTRAINT fk_notice_writer FOREIGN KEY (writer_id) REFERENCES member (id);

CREATE TABLE notice_target_platform (
    notice_id BIGINT      NOT NULL,
    platform  VARCHAR(20) NOT NULL,
    CONSTRAINT fk_notice_target_platform_notice FOREIGN KEY (notice_id) REFERENCES notice (id)
);

CREATE INDEX idx_notice_target_platform_notice_id ON notice_target_platform (notice_id);

-- rollback ALTER TABLE notice DROP CONSTRAINT IF EXISTS fk_notice_writer;
-- rollback ALTER TABLE notice DROP COLUMN IF EXISTS title;
-- rollback ALTER TABLE notice DROP COLUMN IF EXISTS writer_id;
-- rollback ALTER TABLE notice DROP COLUMN IF EXISTS update_policy;
-- rollback DROP TABLE IF EXISTS notice_target_platform;
