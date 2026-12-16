-- liquibase formatted sql

-- changeset yeogong:116-drop-performance-previous-festival-group dbms:postgresql
-- comment: 관리자 공연 소속 변경의 한 단계 되돌리기를 없앤다. 공연을 옮기면 공연명을 옮긴 카드의 축제명으로 바꾸므로
--          되돌리기는 원래 카드로 다시 옮기는 것으로 대신하고, 직전 카드 기록(previous_festival_group_id)은 더 쓰지 않아 지운다.
ALTER TABLE performance DROP COLUMN IF EXISTS previous_festival_group_id;
