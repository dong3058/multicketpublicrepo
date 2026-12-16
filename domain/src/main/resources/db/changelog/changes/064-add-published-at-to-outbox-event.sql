-- liquibase formatted sql

-- changeset yeogong:064-add-published-at-to-outbox-event
-- comment: task.md(fix/cdcToDataPollingTemp) 1~2번 — outbox_event를 WAL(Debezium CDC)로 읽는 대신
--          잠시 동안 10분 주기 폴링(OutboxPollingTasklet)으로 RabbitMQ에 발행한다. CDC는 WAL을 커밋
--          순서대로 한 번만 스트리밍해서 별도의 "이미 발행함" 표시가 필요 없었지만, 폴링은 테이블을
--          반복 조회하므로 이미 발행한 row를 다시 집어가지 않도록 표시할 컬럼이 필요하다.
--          published_at이 NULL인 row만 폴링 대상이고, 발행 성공 시 그 시각으로 채운다 — 이 컬럼
--          기준 부분 인덱스로 폴링 조회(= 큐의 "아직 처리 안 됨" 스캔)를 outbox_event 전체가 아니라
--          미발행분만 훑도록 좁힌다.
ALTER TABLE outbox_event ADD COLUMN published_at TIMESTAMP;
CREATE INDEX idx_outbox_event_unpublished ON outbox_event (id) WHERE published_at IS NULL;

-- rollback DROP INDEX idx_outbox_event_unpublished; ALTER TABLE outbox_event DROP COLUMN published_at;
