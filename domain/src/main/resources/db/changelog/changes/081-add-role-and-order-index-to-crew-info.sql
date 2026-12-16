-- liquibase formatted sql

-- changeset yeogong:081-add-role-and-order-index-to-crew-info
-- comment: task.md 4,5,6번 — 출연진(crew_info)에 자유 텍스트 역할(role)과 창작자 입력 순서 보존용
--          정렬 컬럼(order_index)을 추가한다. cast_staff 컬럼은 그대로 두되 앞으로 DB 기록·정렬
--          기준으로만 쓰고 API 응답에는 더 이상 노출하지 않는다(role이 그 자리를 대신함). 기존 row는
--          role=NULL로 두고, order_index는 공연별로 기존 id 오름차순(=생성 순서)을 그대로 순번화해
--          백필한다 — 기존 데이터도 안정적인 노출 순서를 갖게 하기 위함.
ALTER TABLE crew_info ADD COLUMN IF NOT EXISTS role VARCHAR(50);
ALTER TABLE crew_info ADD COLUMN IF NOT EXISTS order_index INTEGER;

UPDATE crew_info c
SET order_index = sub.rn
FROM (
    SELECT id, ROW_NUMBER() OVER (PARTITION BY performance_id ORDER BY id) - 1 AS rn
    FROM crew_info
) sub
WHERE c.id = sub.id
  AND c.order_index IS NULL;

ALTER TABLE crew_info ALTER COLUMN order_index SET DEFAULT 0;
ALTER TABLE crew_info ALTER COLUMN order_index SET NOT NULL;

-- rollback ALTER TABLE crew_info DROP COLUMN IF EXISTS role;
-- rollback ALTER TABLE crew_info DROP COLUMN IF EXISTS order_index;
