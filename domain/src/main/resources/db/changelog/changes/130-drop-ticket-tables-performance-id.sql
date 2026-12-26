-- liquibase formatted sql

-- changeset yeogong:130-drop-ticket-tables-performance-id dbms:postgresql
-- preconditions onFail:HALT onError:HALT
-- precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM (SELECT performance_id, season_id FROM ticket_info UNION ALL SELECT performance_id, season_id FROM ticket_date UNION ALL SELECT performance_id, season_id FROM discount) t LEFT JOIN performance_season s ON s.id = t.season_id WHERE t.performance_id IS NOT NULL AND s.performance_id IS DISTINCT FROM t.performance_id
-- comment: 티켓 종류·회차·할인의 공연은 시즌(season_id → performance_season.performance_id)으로 정해진다. 조인을 아끼려고
--          함께 두던 performance_id는 조회 시간 차이가 무시할 만한데(공연 10만 건에서 0.02ms와 0.03ms) 쓸 때마다 같이 맞춰야
--          하고 어긋나도 DB가 막지 못해 지운다. 시즌이 없거나 시즌의 공연과 performance_id가 다른 행이 있으면 지우는 순간
--          원래 공연을 알 수 없게 되므로, precondition으로 확인해 있으면 기동을 멈춘다(HALT) — 사람이 보고 정리한다.
--          공연 단위 조회는 uq_performance_season_no(performance_id, season_no)와 각 테이블의 season_id 인덱스(119)를 탄다.
DROP INDEX IF EXISTS idx_ticket_info_performance;
DROP INDEX IF EXISTS idx_ticket_date_performance_enable_date;
DROP INDEX IF EXISTS idx_discount_performance;

-- 외래키 제약은 컬럼과 함께 지워진다.
ALTER TABLE ticket_info DROP COLUMN IF EXISTS performance_id;
ALTER TABLE ticket_date DROP COLUMN IF EXISTS performance_id;
ALTER TABLE discount    DROP COLUMN IF EXISTS performance_id;

-- rollback ALTER TABLE ticket_info ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);
-- rollback ALTER TABLE ticket_date ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);
-- rollback ALTER TABLE discount ADD COLUMN IF NOT EXISTS performance_id BIGINT REFERENCES performance(id);
-- rollback UPDATE ticket_info t SET performance_id = s.performance_id FROM performance_season s WHERE s.id = t.season_id;
-- rollback UPDATE ticket_date t SET performance_id = s.performance_id FROM performance_season s WHERE s.id = t.season_id;
-- rollback UPDATE discount t SET performance_id = s.performance_id FROM performance_season s WHERE s.id = t.season_id;
-- rollback CREATE INDEX IF NOT EXISTS idx_ticket_info_performance ON ticket_info (performance_id);
-- rollback CREATE INDEX IF NOT EXISTS idx_ticket_date_performance_enable_date ON ticket_date (performance_id, enable_date);
-- rollback CREATE INDEX IF NOT EXISTS idx_discount_performance ON discount (performance_id);
