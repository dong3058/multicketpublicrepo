-- liquibase formatted sql

-- changeset yeogong:111-settlement-transfer-attempt
-- comment: 지급요청을 "관리자 요청(PROCESSING) → outbox 소비로 이니시스 지급요청(REQUESTED)" 흐름으로 바꾸면서 필요한 컬럼을 추가한다.
--          transfer_attempt는 초기화 후 새 X-Request-ID를 만들 시도 차수, pay_date는 이니시스에 보낸 지급일자,
--          last_transfer_error는 최근 초기화 사유다. FAIL 상태는 없어지고 PENDING으로 초기화하는 방식으로 바뀌어 기존 FAIL 행은 PENDING으로 옮긴다.
--          SUCCESS 상태와 success_at 컬럼도 없앤다(아래 참고).
ALTER TABLE settlement ADD COLUMN transfer_attempt INTEGER NOT NULL DEFAULT 0;
ALTER TABLE settlement ADD COLUMN pay_date DATE;
ALTER TABLE settlement ADD COLUMN last_transfer_error VARCHAR(500);
UPDATE settlement SET status = 'PENDING' WHERE status = 'FAIL';
-- SUCCESS(송금결과 확정) 상태도 없앤다 — 이니시스에 지급요청이 접수된 것까지만 추적하므로 기존 SUCCESS 행은 REQUESTED로
-- 옮기고, SUCCESS 전이 시각(success_at) 컬럼은 지운다.
UPDATE settlement SET status = 'REQUESTED' WHERE status = 'SUCCESS';
ALTER TABLE settlement DROP COLUMN success_at;

-- rollback ALTER TABLE settlement ADD COLUMN success_at TIMESTAMP;
-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS last_transfer_error;
-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS pay_date;
-- rollback ALTER TABLE settlement DROP COLUMN IF EXISTS transfer_attempt;
