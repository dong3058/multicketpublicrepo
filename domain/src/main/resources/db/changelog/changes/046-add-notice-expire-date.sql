-- changeset dev:046-add-notice-expire-date
-- comment: 공지 폴링(앱 업데이트/긴급공지) 조회를 위한 만료 시각 컬럼 추가 (task.md 1~3번)
ALTER TABLE notice ADD COLUMN expire_date TIMESTAMP;
