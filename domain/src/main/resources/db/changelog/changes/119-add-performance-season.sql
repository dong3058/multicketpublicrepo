-- liquibase formatted sql

-- changeset yeogong:119-add-performance-season
-- comment: 공연-시즌 구조 도입. 회차·티켓 종류·할인을 시즌에 묶는다(performance_id는 조회용으로 그대로 둔다).
--          창작자가 등록한 기존 공연은 전부 1번 시즌 하나로 옮기고, 오픈런은 마지막 회차를 종료일로 채운다.
--          예전 오픈런 예약 변경·요일 스케줄 테이블(open_run_schedule, open_run_schedule_change,
--          amount_change, ticket_info_change, discount_change)은 코드에서 더 이상 쓰지 않지만 여기서 지우지 않는다 —
--          남은 데이터 확인 후 별도 changeset으로 지운다 — `120-drop-legacy-open-run-tables.sql`에서 삭제함.
-- validCheckSum: 9:056715dbbfbe42d3c667f22883d433a7
CREATE TABLE IF NOT EXISTS performance_season (
    id               BIGSERIAL PRIMARY KEY,
    performance_id   BIGINT    NOT NULL REFERENCES performance(id),
    season_no        INT       NOT NULL,
    start_date       TIMESTAMP,
    end_date         TIMESTAMP,
    ticket_open_date TIMESTAMP,
    amount           BIGINT,
    deleted          BOOLEAN   NOT NULL DEFAULT FALSE,
    create_date      TIMESTAMP,
    update_date      TIMESTAMP,
    CONSTRAINT uq_performance_season_no UNIQUE (performance_id, season_no)
);

ALTER TABLE ticket_info ADD COLUMN IF NOT EXISTS season_id BIGINT REFERENCES performance_season(id);
ALTER TABLE ticket_date ADD COLUMN IF NOT EXISTS season_id BIGINT REFERENCES performance_season(id);
ALTER TABLE discount    ADD COLUMN IF NOT EXISTS season_id BIGINT REFERENCES performance_season(id);

CREATE INDEX IF NOT EXISTS idx_ticket_info_season_id ON ticket_info (season_id);
CREATE INDEX IF NOT EXISTS idx_ticket_date_season_id ON ticket_date (season_id);
CREATE INDEX IF NOT EXISTS idx_discount_season_id    ON discount (season_id);

INSERT INTO performance_season (performance_id, season_no, start_date, end_date, ticket_open_date, amount, deleted, create_date, update_date)
SELECT p.id,
       1,
       p.start_date,
       (SELECT MAX(td.enable_date) FROM ticket_date td WHERE td.performance_id = p.id AND td.deleted = FALSE),
       p.ticket_open_date,
       p.ticket_amount,
       p.deleted,
       now(),
       now()
FROM performance p
WHERE p.kopis_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM performance_season s WHERE s.performance_id = p.id);

UPDATE ticket_info ti SET season_id = s.id
FROM performance_season s WHERE s.performance_id = ti.performance_id AND s.season_no = 1 AND ti.season_id IS NULL;
UPDATE ticket_date td SET season_id = s.id
FROM performance_season s WHERE s.performance_id = td.performance_id AND s.season_no = 1 AND td.season_id IS NULL;
UPDATE discount d SET season_id = s.id
FROM performance_season s WHERE s.performance_id = d.performance_id AND s.season_no = 1 AND d.season_id IS NULL;

-- 오픈런은 종료일 없이(null) 저장돼 있었다 — 이제 시즌 마지막 회차가 공연 종료일이다.
UPDATE performance p SET end_date = s.end_date
FROM performance_season s
WHERE s.performance_id = p.id AND s.season_no = 1 AND p.kopis_id IS NULL AND p.is_open_run = TRUE;

-- rollback ALTER TABLE ticket_info DROP COLUMN IF EXISTS season_id; ALTER TABLE ticket_date DROP COLUMN IF EXISTS season_id; ALTER TABLE discount DROP COLUMN IF EXISTS season_id; DROP TABLE IF EXISTS performance_season;
