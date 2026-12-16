-- liquibase formatted sql

-- changeset yeogong:063-add-failure-tracking-to-inbox-event
-- comment: failed_event 테이블/API를 inbox_event로 완전히 흡수하기 위한 컬럼 추가. 기존
--          failed_event는 다운스트림 큐(memberEventQueue 등)별로 별도 DLX 기록을 남기던 구조였는데,
--          그 다운스트림 큐들이 outboxEventQueue 소비측(RabbitMqManager) 안으로 직접 흡수되면서
--          "실패"라는 사건이 이제 항상 inbox_event.event_id 하나로 귀결된다 — 그래서 실패 사유를
--          별도 테이블이 아니라 이 컬럼에 바로 남긴다. status는 기존 RECEIVED/DONE 2단계에
--          FAILED(재시도까지 실패해 관리자 확인이 필요)/IGNORED(관리자가 확인만 하고 재실행하지
--          않기로 한 종결 상태)를 추가한다. failed_event 테이블 자체는 과거 기록 보존을 위해
--          드롭하지 않는다 — 코드에서만 더 이상 쓰지 않는다(docs/OUTBOX_CDC_FLOW_DEV.md 참고).
ALTER TABLE inbox_event ADD COLUMN failure_reason TEXT;

-- rollback ALTER TABLE inbox_event DROP COLUMN failure_reason;
