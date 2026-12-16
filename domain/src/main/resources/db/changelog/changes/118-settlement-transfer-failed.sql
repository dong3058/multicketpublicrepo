-- liquibase formatted sql

-- changeset yeogong:118-settlement-transfer-failed
-- comment: 지급요청 실패를 PENDING 초기화 대신 FAILED(이니시스 확인요망) 상태로 남기는 흐름으로 바꾸면서, 관리자가 결과를
--          정정할 때 같은 시도의 inbox 행을 찾도록 지급요청 outbox 이벤트 id(transfer_event_id)를 둔다.
--          status는 VARCHAR라 FAILED 값 추가에 스키마 변경이 필요 없다. 이 컬럼 전에 시작한 지급요청은 NULL로 남는다.
ALTER TABLE settlement ADD COLUMN transfer_event_id UUID;

-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS transfer_event_id;
