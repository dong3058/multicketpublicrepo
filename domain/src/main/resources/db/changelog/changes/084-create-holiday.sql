-- liquibase formatted sql

-- changeset yeogong:084-create-holiday
-- comment: task.md 1번 — 공공데이터포털 공휴일을 연 단위로 적재한다. 공휴일인 날짜만 holiday에 넣고
--          (토·일은 코드에서 요일로 판정), 연 단위 적재 완료 여부는 holiday_year_sync로 구분한다.
CREATE TABLE IF NOT EXISTS holiday (
    id BIGSERIAL PRIMARY KEY,
    holiday_date DATE NOT NULL,
    holiday_name VARCHAR(255) NOT NULL,
    create_date TIMESTAMP,
    update_date TIMESTAMP,
    CONSTRAINT uq_holiday_holiday_date UNIQUE (holiday_date)
);

CREATE TABLE IF NOT EXISTS holiday_year_sync (
    id BIGSERIAL PRIMARY KEY,
    sync_year INT NOT NULL,
    create_date TIMESTAMP,
    update_date TIMESTAMP,
    CONSTRAINT uq_holiday_year_sync_sync_year UNIQUE (sync_year)
);

-- rollback DROP TABLE IF EXISTS holiday_year_sync;
-- rollback DROP TABLE IF EXISTS holiday;
