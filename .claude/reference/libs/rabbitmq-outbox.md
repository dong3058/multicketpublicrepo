# RabbitMQ · Outbox · Debezium

## 흐름
`OutboxEventPublisher.publish(type, payload)` (도메인 트랜잭션 안) → `outbox_event` → **현재는 `OutboxPollingScheduler`(30초)**, 원래는 Debezium `OutboxCdcEngine`(주석 처리, 되돌릴 예정) → 타입별 큐 `outbox.<OutboxQueue>` → `RabbitMqManager.processOutboxBatch/processByType` → `inbox_event`.

## 새 이벤트 추가 체크
1. `OutboxEventType`에 상수 추가(domain).
2. `OutboxQueue`(infra)에 매핑 — 같은 외부 시스템·성격끼리 묶는다. 외부 상태를 바꾸거나 건별 결과가 필요하면 `singleMessage = true`(1건씩, prefetch 10), 다시 실행해도 같은 결과면 묶음(최대 15건).
3. `RabbitMqManager.processByType`에 `case` 분기 추가 — 소비측 처리는 infra/domain 서비스 호출.
4. 관리자 재실행을 허용할지 `InboxEventService.RETRY_SAFE_TYPES` 판단(멱등할 때만). 알림류는 `ONE_SHOT_TYPES`(한 번만 시도).

## 규칙
- 프로듀서는 이미 열린 `@Transactional` 안에서 호출한다. REQUIRES_NEW 불필요.
- `RabbitTemplate`·`ApplicationEventPublisher`·`@TransactionalEventListener`로 직접 발행하지 않는다. 트랜잭션 없는 프로듀서(AOP, 웹훅)도 outbox를 거친다.
- payload는 JSON 직렬화되는 record/DTO. 엔티티를 넣지 않는다.
- 소비는 at-least-once다. 처리 로직은 중복 실행에 안전해야 하고, 중복 방지는 `inbox_event` 처리권(lease) upsert가 한다.
- 실패는 `inbox_event`에 FAILED + `failure_reason`. 처리권이 만료된 RECEIVED는 매일 03시 배치가 FAILED로 바꾼다.
- 벌크 적재형 소비(USER_LOG)는 적재와 `markDone`을 한 트랜잭션으로 묶는다.

## 테스트
- 실제 메시지 흐름은 로컬 RabbitMQ(5672)로 검증(`OutboxDuplicateDeliveryIntegrationTest`). 큐 선언 배선만 mock(`RabbitMqManagerTest`).

## 자세히
`docs/OUTBOX_CDC_FLOW_DEV.md`
