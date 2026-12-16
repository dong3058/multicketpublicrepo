-- liquibase formatted sql

-- changeset yeogong:115-festival-performance-pinned-group dbms:postgresql
-- comment: 축제 카드 합치기를 카드끼리 합치기에서 공연 소속 변경으로 바꾼다.
--          previous_festival_group_id는 관리자가 옮기기 바로 전 카드(한 단계 되돌리기용, 되돌리면 NULL),
--          festival_group_pinned는 관리자가 소속을 정한 공연 표시로 매일 묶음 재계산이 공연명으로 다시 묶지 않는다.
--          카드끼리 합친 기록(merged_into_group_id)은 더 쓰지 않아 지운다.
ALTER TABLE performance ADD COLUMN IF NOT EXISTS previous_festival_group_id BIGINT;
ALTER TABLE performance ADD COLUMN IF NOT EXISTS festival_group_pinned BOOLEAN NOT NULL DEFAULT FALSE;

-- 이미 카드끼리 합쳐 둔 대상 카드의 공연은 소속을 정한 공연으로 바꿔, 컬럼을 지운 뒤 재계산이 합치기를 풀지 않게 한다.
UPDATE performance p
   SET festival_group_pinned = TRUE
  FROM festival_group g
 WHERE g.merged_into_group_id = p.festival_group_id;

ALTER TABLE festival_group DROP COLUMN IF EXISTS merged_into_group_id;
