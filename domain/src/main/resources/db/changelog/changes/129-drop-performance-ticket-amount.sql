-- liquibase formatted sql

-- changeset yeogong:129-drop-performance-ticket-amount
-- comment: 공연의 좌석 수 비정규화 컬럼을 지운다. 활성 시즌의 좌석 수(performance_season.amount) 사본이었는데, 목록·검색은 쓰지 않고
--          단건 조회에서만 읽어 조인 대비 이득이 없었다. 재고 복원 상한이 회차의 시즌이 아니라 활성 시즌 값을 보는 버그의
--          원인이기도 했다. 롤백은 컬럼을 다시 만들고 활성 시즌 좌석 수로 채운다 — 아직 끝나지 않은 가장 앞 시즌, 모두 끝났으면
--          가장 최근 시즌(PerformanceSeasonService.resolveCurrent와 같은 규칙), 시즌까지 삭제된 공연은 저장된 current_season_id.
ALTER TABLE performance DROP COLUMN IF EXISTS ticket_amount;

-- rollback ALTER TABLE performance ADD COLUMN IF NOT EXISTS ticket_amount BIGINT;
-- rollback UPDATE performance p SET ticket_amount = cs.amount FROM performance_season cs WHERE cs.id = COALESCE((SELECT s.id FROM performance_season s WHERE s.performance_id = p.id AND s.deleted = FALSE AND (s.end_date IS NULL OR s.end_date >= now()) ORDER BY s.season_no ASC LIMIT 1), (SELECT s.id FROM performance_season s WHERE s.performance_id = p.id AND s.deleted = FALSE ORDER BY s.season_no DESC LIMIT 1), p.current_season_id);
