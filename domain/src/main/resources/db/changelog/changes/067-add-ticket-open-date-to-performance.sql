-- liquibase formatted sql

-- changeset yeogong:067-add-ticket-open-date-to-performance
-- comment: 공연에 "예매 가능 일자"(ticket_open_date) 컬럼을 추가한다(task.md 7-5). 첫공연 시작일
--          (start_date)·마지막 공연일(end_date)은 이미 있고, 이 컬럼을 기준으로 "오픈예정" 여부
--          (조회 시각이 이 값 이전인지)를 판별한다. 기존 공연은 start_date로 백필한다 —
--          "이미 예매가 시작된 상태"로 취급되어 신규 필드 도입으로 갑자기 오픈예정으로 잘못 표시되지
--          않도록 하기 위함이다. start_date 자체가 NULL인(DB 제약상 nullable) 레거시 행은 now()로
--          백필해 SET NOT NULL이 실패하지 않게 한다.
ALTER TABLE performance ADD COLUMN IF NOT EXISTS ticket_open_date TIMESTAMP;
UPDATE performance SET ticket_open_date = COALESCE(start_date, now()) WHERE ticket_open_date IS NULL;
ALTER TABLE performance ALTER COLUMN ticket_open_date SET NOT NULL;

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS ticket_open_date;
