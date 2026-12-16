-- liquibase formatted sql

-- changeset yeogong:083-add-title-content-to-banner
-- comment: task.md 2번 — 홈 배너에 제목(title)/내용(content) 필드를 추가한다. 기존 배너는 둘 다
--          없어도 되는 값이라 nullable로 두고 백필하지 않는다(이미지·링크만 있던 기존 배너는 계속
--          제목/내용 없이 노출).
ALTER TABLE banner ADD COLUMN IF NOT EXISTS title VARCHAR(200);
ALTER TABLE banner ADD COLUMN IF NOT EXISTS content TEXT;

-- rollback ALTER TABLE banner DROP COLUMN IF EXISTS title;
-- rollback ALTER TABLE banner DROP COLUMN IF EXISTS content;
