-- liquibase formatted sql

-- changeset yeogong:085-add-sales-dates-to-oversea-performance
-- comment: 해외 공연(oversea_performance)에 Ticketmaster 상세 API의 sales.public.start/endDateTime
--          (예매 가능 기간)을 기록할 컬럼을 추가한다. 공연 자체 날짜(start_date/end_date)와는 별개
--          값이고, 아직 조회 필터링에는 쓰지 않고 기록만 해두는 단계다.
-- validCheckSum: 9:cf4e8829642d2e3b135a481db518e069
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS sales_start_date TIMESTAMP;
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS sales_end_date TIMESTAMP;

-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS sales_start_date;
-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS sales_end_date;
