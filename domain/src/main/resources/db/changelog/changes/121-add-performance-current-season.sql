-- liquibase formatted sql

-- changeset yeogong:121-add-performance-current-season
-- comment: 공연의 활성(대표) 시즌 id 비정규화 컬럼. start_date/ticket_open_date/end_date도 활성 시즌 값으로 다시 맞춘다. 아직 끝나지 않은 가장 앞 시즌, 모두 끝났으면 가장 최근 시즌으로
--          채운다(PerformanceSeasonService.resolveCurrent와 같은 규칙). 이후로는 시즌 생성·수정과 공개 상세 조회의
--          불일치 감지(PerformanceSeasonService.refreshCurrentSeason)가 갱신한다.
ALTER TABLE performance ADD COLUMN IF NOT EXISTS current_season_id BIGINT;

UPDATE performance p SET current_season_id = COALESCE(
    (SELECT s.id FROM performance_season s
     WHERE s.performance_id = p.id AND s.deleted = FALSE AND (s.end_date IS NULL OR s.end_date >= now())
     ORDER BY s.season_no ASC LIMIT 1),
    (SELECT s.id FROM performance_season s
     WHERE s.performance_id = p.id AND s.deleted = FALSE
     ORDER BY s.season_no DESC LIMIT 1))
WHERE p.kopis_id IS NULL;

UPDATE performance p SET start_date = s.start_date, ticket_open_date = s.ticket_open_date, end_date = s.end_date
FROM performance_season s
WHERE s.id = p.current_season_id AND p.kopis_id IS NULL;

-- rollback ALTER TABLE performance DROP COLUMN IF EXISTS current_season_id;
