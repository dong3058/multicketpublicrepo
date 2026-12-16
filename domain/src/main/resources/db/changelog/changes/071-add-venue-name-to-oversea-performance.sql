-- liquibase formatted sql

-- changeset yeogong:071-add-venue-name-to-oversea-performance
-- comment: 해외 공연에 공연장명(venue_name) 컬럼을 추가한다(task.md 5-1). 앱이 해외 공연 상세
--          화면을 두지 않기로 하면서 목록 카드가 스스로 공연장명을 채워야 하는데, 지금까지는
--          Ticketmaster venue의 city/country/address만 저장하고 name은 저장하지 않았다.
--          기존 행은 다음 배치 동기화(TicketmasterDetailItemProcessor) 때 채워지므로 백필하지 않는다.
ALTER TABLE oversea_performance ADD COLUMN IF NOT EXISTS venue_name VARCHAR(255);

-- rollback ALTER TABLE oversea_performance DROP COLUMN IF EXISTS venue_name;
