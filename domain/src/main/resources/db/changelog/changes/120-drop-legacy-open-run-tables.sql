-- liquibase formatted sql

-- changeset yeogong:120-drop-legacy-open-run-tables
-- comment: 시즌 구조로 바뀌며 쓰지 않게 된 옛 오픈런 테이블을 지운다 — 요일 스케줄(open_run_schedule)과
--          가격·티켓·할인·스케줄 예약 변경 섀도우 테이블 4개. 정산 시스템·오픈런 예약 변경이 운영에 쓰인 적이 없어
--          보존할 데이터가 없다. 119에서 기존 회차·티켓·할인은 이미 1번 시즌으로 옮겼다.
DROP TABLE IF EXISTS open_run_schedule_change;
DROP TABLE IF EXISTS amount_change;
DROP TABLE IF EXISTS ticket_info_change;
DROP TABLE IF EXISTS discount_change;
DROP TABLE IF EXISTS open_run_schedule;

-- 지운 테이블은 되돌릴 데이터가 없어 롤백 구문을 두지 않는다.
