-- liquibase formatted sql

-- changeset yeogong:125-add-s3-file-verification dbms:postgresql
-- comment: 업로드 완료 웹훅 뒤 이미지 워커가 스토리지의 파일을 끝까지 디코딩해 검증한다. 이미지가 아닌 파일(위장·손상,
--          용량·해상도 초과)은 지우지 않고 실패로 남겨 두려고 실패 여부와 사유 컬럼을 추가한다.
ALTER TABLE s3_file ADD COLUMN IF NOT EXISTS verification_failed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE s3_file ADD COLUMN IF NOT EXISTS verification_failure_reason TEXT;

-- rollback ALTER TABLE s3_file DROP COLUMN IF EXISTS verification_failure_reason;
-- rollback ALTER TABLE s3_file DROP COLUMN IF EXISTS verification_failed;
