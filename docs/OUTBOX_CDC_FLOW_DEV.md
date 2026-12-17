# Outbox → 발행(폴링/CDC) → RabbitMQ → Inbox 흐름

> 파일 위치: `docs/OUTBOX_CDC_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.outbox.*`, `com.yeogong.demo.config.mq.*`
> 설계 이유·트레이드오프는 `OutboxEventPublisher`/`OutboxCdcEngine`(주석)/`OutboxPollingScheduler`/`OutboxEvent`/`InboxEvent`/`InboxEventRepository`/`InboxEventStatus`/`OutboxEventType`/`RabbitMqManager`/`OutboxQueue`의 클래스·메서드 주석에 있다.
> 관련 문서: 알림(FCM) 적재·발송은 `ALARM_HISTORY_FLOW_DEV.md`, 정산 지급요청(`SETTLEMENT_TRANSFER`)은 `SETTLEMENT_FLOW.md`, R2 업로드 검증 소비측은 `S3_UPLOAD_FLOW_DEV.md` §3-1.

## 개요

| 항목 | 값 |
|---|---|
| 현재 발행 경로 | CDC 대신 **폴링**(임시, task.md `fix/cdcToDataPollingTemp`) — `OutboxCdcEngine` 전체 주석 처리, `OutboxPollingScheduler`가 30초마다 `outbox_event.published_at IS NULL` 행을 직접 발행 |
| 처리권(lease) | `inbox_event.lease_until`, 유효시간 5분(`InboxEventRepository.PROCESSING_LEASE`) |
| 큐 분리 | `OutboxQueue` enum — 전용 큐 11개 + 옛 단일 큐(`outboxEventQueue`, 소진 전용) + `DLQ` |
| quorum 전달 한도 | `MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT = 2`, 초과 시 브로커가 DLX로 전송 |
| 즉시 DLQ(재시도 없음) | `SETTLEMENT_TRANSFER`(이중 지급 위험) |
| 1회성(재시도 없음) | `MEMBER_REJECTED_MAIL`, `TICKET_MAIL`(`RabbitMqManager.ONE_SHOT_TYPES`) |
| DB 쓰기·DONE 표시 한 트랜잭션 | `USER_LOG`, `USER_LOG_BATCH`(`DONE_IN_SAME_TRANSACTION_TYPES`) |
| 이벤트 1건씩 처리(묶음 아님) | `PER_EVENT_TYPES` 12종(§5 표) |
| 관리자 재실행 허용 | `RETRY_SAFE_TYPES` 17종(§6 표) |
| 멈춘 RECEIVED 정리 | 매일 03시 `stalledInboxEventJob`(§8) |
| outbox를 거치지 않는 예외 | 회원 캐시 즉시 갱신(§9-1), R2 업로드 완료 웹훅(§9-2) |

## 1. 발행 — `OutboxEventPublisher`

```
프로듀서(이미 열린 @Transactional 메서드 안)
        │
        ▼
OutboxEventPublisher.publish(OutboxEventType, payload)
        │
        ▼  [objectMapper로 payload 직렬화]
OutboxPort.save(OutboxEvent{eventId=UUID.randomUUID(), eventType, payload, published_at=NULL})
        │
        ▼  [도메인 변경과 같은 트랜잭션으로 커밋]
outbox_event INSERT
```

| 메서드 | 쓰는 경로 |
|---|---|
| `publish(type, payload)` | 일반 프로듀서 — 직렬화+저장을 한 번에 |
| `prepare(type, payload)` 결과를 `publish(OutboxEvent)` | 이벤트 id를 도메인 행에 먼저 기록해야 하는 경로(정산 지급요청, `SettlementTransferService`) |
| `prepare(type, payload)`만 | 도메인 변경+outbox insert를 SQL 한 문장으로 같이 쓰는 경로(`OrderStockPort.releaseOrder`) — 그 문장이 커밋돼야 행이 생긴다 |

**관련 컴포넌트**
- `OutboxEventPublisher` — 옛 `ApplicationEventPublisher.publishEvent(...)` 자리를 대신하는 발행 창구
- `OutboxEvent` — `eventId`(UUID)/`eventType`/`payload`(JSON)/`occurredAt`/`publishedAt` 보유 엔티티

## 2. (임시) 미발행 이벤트 발행 — `OutboxPollingScheduler`

```
@Scheduled(cron = "*/30 * * * * *")
        │
        ▼  [@Transactional, 메서드 전체가 트랜잭션 하나]
OutboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(최대 200건)
        │
        ▼  0건 → 종료
  각 OutboxEvent 마다
        ├─ rabbitTemplate.convertAndSend(OUTBOX_EVENT_EXCHANGE, outboxQueueName(type),
        │        OutboxCdcMessage(eventId, eventType, payload, occurredAt), biz-id/event-type 헤더)
        └─ event.markPublished()
        │
        ▼  배치 중 하나라도 예외 → 트랜잭션 전체 롤백(앞서 markPublished()한 것도 취소)
           → 이미 나간 MQ 메시지는 되돌릴 수 없어 다음 폴링이 처음부터 다시 발행(at-least-once)
```

- CDC는 WAL을 커밋 순서로 한 번만 읽어 "이미 발행했는지" 표시가 필요 없었지만, 폴링은 테이블을 반복 조회하므로 `published_at`(마이그레이션 064)으로 대상을 좁힌다.

## 3. 큐 배정 — `OutboxQueue`

| 큐(`outbox.<이름>`) | 처리 단위 | 이벤트 타입 |
|---|---|---|
| INICIS | 1건씩(prefetch 10) | `PLATFORM_PARTNER_REGISTER`/`UPDATE`/`CONTACT_SYNC`, `SETTLEMENT_TRANSFER` |
| MEMBER | 1건씩 | `MEMBER_UPDATE`, `MEMBER_DELETE` |
| CACHE | 최대 15건 묶음 | `MAINTENANCE_REDIS_EVICT`, `PERFORMANCE_DETAIL_CACHE_EVICT`, `CONSENT_DOCUMENT_CACHE_EVICT`, `URGENT_NOTICE_CACHE_EVICT`, `PERFORMANCE_AUTOCOMPLETE_SYNC`, `FESTIVAL_CARD_CACHE_EVICT` |
| MEMBER_REJECTED_MAIL | 최대 15건 묶음 | `MEMBER_REJECTED_MAIL` |
| TICKET_MAIL | 최대 15건 묶음 | `TICKET_MAIL` |
| INQUIRY_CREATED_SLACK | 최대 15건 묶음 | `INQUIRY_CREATED_SLACK` |
| CREATOR_WHITELIST_BYPASS_SLACK | 최대 15건 묶음 | `CREATOR_WHITELIST_BYPASS_SLACK` |
| PAYMENT_WEBHOOK_REORDER_SLACK | 최대 15건 묶음 | `PAYMENT_WEBHOOK_REORDER_SLACK` |
| NOTIFICATION | 1건씩(prefetch 10) | `TICKET_NOTIFICATION`, `PERFORMANCE_NOTICE_NOTIFICATION` |
| USER_LOG | 최대 15건 묶음 | `USER_LOG`(배포 전 적재분만 남음), `USER_LOG_BATCH`(현재 발행) |
| R2_OBJECT_UPLOAD(legacy) | 최대 15건 묶음 | `R2_OBJECT_UPLOAD` — 더 이상 발행되지 않음, 전환 전 적재분·관리자 재실행만 소비 |
| `outboxEventQueue`(옛 단일 큐) | 최대 15건 묶음, consumer 1개 | 큐 분리 전 쌓인 모든 타입 — 운영·dev 큐가 비어 있는 것을 확인한 뒤 선언·소비 코드(`MqConstants.LEGACY_OUTBOX_EVENT_QUEUE`)와 함께 제거 예정 |

- 기동 시 `OutboxQueue`가 모든 `OutboxEventType`이 큐에 배정됐는지 정적 검증한다(누락 시 `IllegalStateException`으로 즉시 기동 실패).

## 4. 소비 — `RabbitMqManager.processOutboxBatch`

```
큐 컨슈머(단건 리스너 또는 최대 15건 배치 리스너)
        │
        ▼
processOutboxBatch(messages)
        │
        ▼  메시지마다
beginProcessing(message)
  ├─ ALARM_TYPES(TICKET_NOTIFICATION/PERFORMANCE_NOTICE_NOTIFICATION)
  │    → tryBeginAlarmProcessing  (처리권 upsert + alarm_history insert를 SQL 한 문장, ALARM_HISTORY_FLOW_DEV.md §3)
  └─ 그 외 → tryBeginProcessing   (처리권 upsert만)
       └─ 이미 DONE/처리 중(lease 유효) → 스킵
        │
        ▼  처리권을 잡은 게 하나도 없으면 종료
Map<OutboxEventType, List<Message>> byType   (LinkedHashMap, 순서 보존)
        │
        ▼  타입마다
dispatchOutboxEventType(type, messages)
  ├─ PER_EVENT_TYPES(12종, §5) → 메시지 1건씩 processAndMark
  └─ 그 외 → 묶음 전체 한 번에 processAndMark
        │
        ▼
processAndMark → processAndMarkDone → processByType(switch, §5)
  ├─ 성공 → markDone
  │     (DONE_IN_SAME_TRANSACTION_TYPES는 DB 쓰기+markDone을 한 트랜잭션으로 묶어, 커밋 성공 뒤에만 완료 처리)
  └─ 실패 → markFailed(사유)
        ├─ ONE_SHOT_TYPES → 예외를 삼키고 끝(재시도 없음)
        ├─ SETTLEMENT_TRANSFER → AmqpRejectAndDontRequeueException(즉시 DLQ, 재시도 안 함)
        └─ 그 외 → 예외 재전파(배치 재시도 → 소진 시 DLX)
        │
        ▼  (예외가 processOutboxBatch까지 올라오면)
releaseUnsettled — 처리권만 잡고 DONE/FAILED를 못 남긴 이벤트 전부 markFailed(그마저 실패하면 로그만, RECEIVED로 남아 §8 대상)
```

## 5. 타입별 처리 — `processByType`

| 타입 | 처리 단위 | 핸들러 | 비고 |
|---|---|---|---|
| `MEMBER_DELETE` | 1건씩 | `processMemberEvent`(공연 정리→전 기기 로그아웃→OAuth unlink→이니시스 탈퇴 표시→member 하드 삭제) | 각 단계 멱등, 순서 고정 |
| `MEMBER_UPDATE` | 1건씩 | `redisUserInfoService.evictMemberInfo` | 캐시만 비움, 재조회는 `JwtAuthFilter` |
| `MEMBER_REJECTED_MAIL` | 묶음 | `mailService.sendMemberRejectMail` | 1회성 |
| `MAINTENANCE_REDIS_EVICT` | 묶음 | `maintenanceCacheService.invalidate(targetOs)` | 로컬(L1) 캐시, 인스턴스별 반영 |
| `PLATFORM_PARTNER_REGISTER`/`UPDATE` | 1건씩 | `businessAuthService.processRegistration`/`processUpdate` | 이니시스 AML 파트너 등록/수정(외부 API) |
| `PLATFORM_PARTNER_CONTACT_SYNC` | 1건씩 | `businessAuthService.resyncPartnerContactInfo` | 관리자 재실행 비대상 |
| `INQUIRY_CREATED_SLACK` | 묶음 | `slackService.createSlackMessage`(`buildInquirySlackMsg`) | 중복 발송 저위험 |
| `CREATOR_WHITELIST_BYPASS_SLACK` | 묶음 | `slackService.createSlackMessage`(`buildCreatorWhitelistBypassSlackMsg`) | FYI, 중복 발송 저위험 |
| `PAYMENT_WEBHOOK_REORDER_SLACK` | 묶음 | `slackService.createSlackMessage`(`buildPaymentWebhookReorderSlackMsg`) | 주문 상태 불변경, 중복 발송 저위험 |
| `TICKET_NOTIFICATION`/`PERFORMANCE_NOTICE_NOTIFICATION` | 1건씩 | `sendAlarm`→`FcmNotificationSender.sendAlarm` | 읽음 여부로 중복 노출 방지(ALARM_HISTORY_FLOW_DEV.md) |
| `USER_LOG` | 묶음 | `userLogJdbcRepository.bulkInsert` | 배포 전 적재분만 남음 |
| `USER_LOG_BATCH` | 묶음 | 동일 bulk insert(payload가 `UserLog[]`) | 현재 발행 경로(`UserLogFlushService`) |
| `R2_OBJECT_UPLOAD` | 묶음 | `s3Service.confirmUploads(keys)` | legacy, 더 이상 발행 안 됨 |
| `FESTIVAL_CARD_CACHE_EVICT` | 묶음(1회 호출) | `festivalCardCacheService.invalidateAll()` | 캐시 전체 무효화라 여러 건 와도 한 번 |
| `PERFORMANCE_DETAIL_CACHE_EVICT` | 묶음 | `performanceDetailCacheService.invalidate(performanceId)` | Caffeine L1, 멱등 |
| `CONSENT_DOCUMENT_CACHE_EVICT` | 묶음 | `consentDocumentRedisService.evictCurrentDocuments(generation)` | 관리자 재실행 비대상(§6) |
| `URGENT_NOTICE_CACHE_EVICT` | 묶음 | `noticeRedisService.evictUrgentNotice()` | 멱등 |
| `PERFORMANCE_AUTOCOMPLETE_SYNC` | 묶음 | `performanceAutoCompleteSyncService.sync(performanceId)` | 커밋된 상태로 재동기화, 멱등 |
| `SETTLEMENT_TRANSFER` | 1건씩 | `settlementTransferService.processTransfer` | 실패 시 재시도 없이 즉시 DLQ |
| `TICKET_MAIL` | 1건씩 | `mailService.sendTicketMail` | 1회성 |

**관련 컴포넌트**
- `RabbitMqManager.processByType` — 옛 `EventController`의 5개 메서드 + 이후 옮겨진 모든 프로듀서의 다운스트림 처리가 전부 모인 스위치문
- `AlarmNotificationEvent.isComplete()` — 수신자 단위로 바뀌기 전 옛 payload는 발송을 생략하고 DONE 처리

## 6. 관리자 재실행/확인 — `InboxEventService`

```
retry(id)                                          acknowledge(id)
        │                                                   │
        ▼                                                   ▼
findById(id).assertRetryable()                     findById(id).assertIgnorable()
  ├─ SETTLEMENT_TRANSFER → 거부(정산 관리 API로 유도)   ├─ SETTLEMENT_TRANSFER → 거부
  └─ FAILED/멈춘 RECEIVED 아님 → 거부                   └─ FAILED/멈춘 RECEIVED 아님 → 거부
        │                                                   │
        ▼  RETRY_SAFE_TYPES(아래 표) 아님 → 거부              ▼
RabbitMqManager.retryOutboxEvent                   outboxPort.ignoreIfStopped(id)
  ├─ tryAcquireForRetry 실패(처리 중) → 거부            └─ 0행(처리 중) → 거부
  └─ 성공 → processAndMarkDone(§4와 동일 경로)              └─ 성공 → FAILED → IGNORED
       └─ 성공 DONE / 실패 새 markFailed
```

| 허용(`RETRY_SAFE_TYPES`) | 비고 |
|---|---|
| `MEMBER_UPDATE`/`MEMBER_DELETE` | 멱등 또는 이미 처리된 상태 흡수 |
| `R2_OBJECT_UPLOAD` | `is_updated` 멱등 bulk update |
| `MAINTENANCE_REDIS_EVICT`/`URGENT_NOTICE_CACHE_EVICT`/`PERFORMANCE_AUTOCOMPLETE_SYNC`/`PERFORMANCE_DETAIL_CACHE_EVICT`/`FESTIVAL_CARD_CACHE_EVICT` | 캐시 삭제 또는 DB 상태로 재동기화, 멱등 |
| `INQUIRY_CREATED_SLACK`/`CREATOR_WHITELIST_BYPASS_SLACK`/`PAYMENT_WEBHOOK_REORDER_SLACK` | 중복 발송돼도 관리자 채널 알림만 저위험 |
| `PLATFORM_PARTNER_REGISTER`/`PLATFORM_PARTNER_UPDATE` | 이니시스가 INS 중복↔UPD 미등록을 서로 바꿔 받아 재실행해도 결과 동일 |
| `TICKET_NOTIFICATION`/`PERFORMANCE_NOTICE_NOTIFICATION` | 읽음 여부로 중복 노출 방지, 알림 기록은 최초 처리권 시점에 이미 생성 |
| `USER_LOG`/`USER_LOG_BATCH` | bulk insert가 DONE 표시와 한 트랜잭션이라 FAILED·멈춘 RECEIVED면 삽입도 롤백/미커밋 |

| 제외 | 사유 |
|---|---|
| `SETTLEMENT_TRANSFER` | 조회만 허용, 재실행·확인 모두 차단(`InboxEvent.isSettlementTransfer`) — 정산 관리 API(재시도·결과 정정)가 inbox까지 함께 처리 |
| `MEMBER_REJECTED_MAIL`/`TICKET_MAIL` | 메일 1회성 — 재실행하면 중복 발송 |
| `PLATFORM_PARTNER_CONTACT_SYNC` | 중복 호출 멱등 여부 미확인, 보수적 제외 |
| `CONSENT_DOCUMENT_CACHE_EVICT` | `RETRY_SAFE_TYPES`에 없음 — 재실행 요청 시 거부, `acknowledge`로만 종결 |

## 7. DLQ 소비 — `RabbitMqManager` DLQ 리스너

```
DLQ(1건씩, consumer 3개)
        │
        ▼
recordFailedMessage(message)
        │
        ▼
resolveOriginQueue(x-death 헤더)
  ├─ isOutboxQueue(원본 큐) → recordDeadLetteredOutboxEvent
  │     ├─ biz-id/event-type 헤더로 먼저 식별, 없으면 본문(OutboxCdcMessage) 파싱
  │     ├─ SETTLEMENT_TRANSFER → recordDeadLetteredTransfer
  │     │     (inbox FAILED + 정산 markNeedsInicisCheck를 한 트랜잭션, "이니시스 확인요망")
  │     └─ 그 외 → markDeadLettered(eventId) → inbox FAILED
  └─ x-death 헤더 없음(outbox 큐 아님, legacy) → recordDirectFailure
        (새 event_id 발급, TICKET_NOTIFICATION으로 고정 기록 — 배포 전 적재분 전용,
         FcmNotificationSender의 옛 직접 DLQ 발행이 제거되어 지금은 새로 생기지 않음)
```

**관련 컴포넌트**
- `OutboxEventRepository.findByEventId` — DLQ 메시지 본문이 깨졌을 때 같은 `event_id`로 원본 payload 복구(지급요청 전용)

## 8. 멈춘 RECEIVED 정리 — `stalledInboxEventJob` (매일 03시, `StalledInboxEventScheduler`)

```
stalledInboxEventJob
  beforeJob: cutoff = InboxEventRepository.currentDbTime()  (재시작이면 최초 값 유지)
        │
        ▼
stalledInboxEventManagerStep
  └─ StalledInboxEventPartitioner: 대상(RECEIVED, lease_until NULL 또는 < cutoff) id MIN/MAX → 4등분
        │  파티션마다 병렬
        ▼
stalledInboxEventWorkerStep
  reader: 구간 안 대상 id를 id 순 100건씩(keyset — 앞 행이 FAILED로 빠져도 밀리지 않음)
  writer: InboxEventRepository.failStalledReceived(ids)
          — 지금도 RECEIVED이고 처리권이 만료된 행만 FAILED로 UPDATE(다시 처리권을 잡았거나 끝난 행은 제외)
```

- 타입과 관계없이 FAILED로 바꾸기만 한다 — 재실행 여부는 그 뒤 관리자가 §6 표 기준으로 판단한다.

## 9. outbox를 거치지 않는 예외

### 9-1. 회원 캐시 즉시 갱신 — `MemberCacheRefresher`

```
회원 변경 트랜잭션(@Transactional)
        │
        ▼
MemberCacheRefresher.refreshAfterCommit(memberId)
  ├─ 트랜잭션 동기화 활성 → afterCommit 콜백 등록
  └─ 비활성 → 즉시 실행
        │
        ▼  [커밋 이후, REQUIRES_NEW 읽기 전용 트랜잭션]
MemberPort.findById(memberId)
  ├─ 없음 → RedisUserInfoService.evictMemberInfo
  └─ 있음 → RedisUserInfoService.setRedisUserInfo(member JSON)
        │
        ▼  예외 → evictMemberInfo(다음 요청에서 JwtAuthFilter가 DB로 다시 채움)
```

### 9-2. R2 업로드 완료 웹훅 — `R2UploadVerificationPublisher`

```
R2WebhookController.handleObjectEvent()  (서명·타임스탬프 검증 통과 후)
        │
        ▼
R2UploadVerificationPublisher.publish(event)
  rabbitTemplate.convertAndSend("", "r2.uploadVerification", event, correlation)
        │
        ▼
correlation.getFuture().get(5, SECONDS)   ← 브로커 publisher confirm 동기 대기
  ├─ ack 못 받음/타임아웃/returned(라우팅 실패) → 예외 → 웹훅 500(보낸 쪽이 재전송)
  └─ ack → 웹훅 200
```

- 함께 커밋할 DB 변경이 없는 웹훅이라 outbox 보장이 의미가 없어, 대신 publisher confirm을 동기로 기다려 실패를 즉시 호출자에게 알린다. `inbox_event` 처리권도 쓰지 않는다 — 소비측(`R2UploadVerificationListener`)이 같은 key를 다시 받아도 같은 값으로 덮어써 중복 전달 자체가 안전하다.

## 10. 큐 선언 — quorum, 전달 한도, legacy

```
outbox.* 큐(RabbitMqManager.createOutboxQueue)
  quorum, x-delivery-limit=2, deadLetterExchange=DLX, deadLetterRoutingKey=DLQ
  └─ 같은 이름의 classic 큐가 이미 있어 선언 거부 → 기동은 막지 않고 기존 큐 그대로 소비(로그만 남김)

outboxEventQueue(RabbitMqManager.createLegacyOutboxQueue)
  classic 유지(quorum 전환 안 함) — x-dead-letter-exchange/routing-key만 설정
```

- 발행 메시지에 `biz-id`/`event-type` 헤더를 함께 실어, DLQ 소비가 본문 역직렬화 없이도 이벤트를 식별하게 한다(§7).

## 11. CDC 설정값 (현재 비활성 — `OutboxCdcEngine` 전체 주석 처리)

| 설정 | 값 | 의미 |
|---|---|---|
| `plugin.name` | `pgoutput` | Postgres 표준 로지컬 디코딩, 별도 익스텐션 불필요 |
| `slot.name` / `publication.name` | `outbox_cdc_slot` / `outbox_cdc_publication` | 자체 이름 — 프로바이더 내장 publication에 얹지 않음 |
| `table.include.list` | `public.outbox_event` | 이 테이블만 캡처 |
| `snapshot.mode` | `no_data` | 기존 row 백필 안 함, 연결 이후 커밋만 스트리밍 |
| `time.precision.mode` | `connect` | TIMESTAMP를 항상 epoch millis로 직렬화 |
| `offset.storage` | `FileOffsetBackingStore`(named volume `debezium_offset_data`) | 단일 서버 배포 전제, 수평 확장 시 JDBC 기반으로 교체 필요 |
| `@Profile` | `!test` | 로컬 test DB에 `wal_level=logical` 없음 |
| 엔진 비정상 종료 | supervisor가 5초 후 새 엔진으로 재시작, 마지막 커밋 오프셋부터 재개(at-least-once) | |

되돌릴 때(`fix/cdcToDataPollingTemp` 임시 전환 이전으로): `OutboxCdcEngine`/`cdc.*`(`application-dev.yaml`)/`CDC_*`(`docker-compose.yml`) 주석 해제 + `OutboxPollingScheduler`/`OutboxEvent.publishedAt`/마이그레이션 064 제거. 되돌리기 전까지는 폴링 주기(30초)만큼 이벤트 발행이 지연될 수 있다(CDC는 WAL 커밋 즉시 발행).

운영 1회성 수동 작업(REPLICATION 권한 필요, 코드 자동화 불가 — DB 프로바이더를 바꿀 때마다 새 인스턴스에서 재실행):

```sql
CREATE ROLE outbox_cdc_replication WITH REPLICATION LOGIN PASSWORD '...';
GRANT SELECT ON outbox_event TO outbox_cdc_replication;
CREATE PUBLICATION outbox_cdc_publication FOR TABLE outbox_event;
```

- 접속 정보(`CDC_DATABASE_*`)는 `DATABASE_URL`(커넥션 풀러)이 아니라 direct connection이어야 한다 — 로지컬 복제 프로토콜은 pgbouncer 같은 트랜잭션 풀러를 통과하지 못한다.

## 데이터 모델

### `outbox_event` (changelog 061, 064)

| 컬럼 | 설명 |
|---|---|
| `event_id` | UUID, unique — MQ 발행·inbox 중복 방지 키로 그대로 재사용 |
| `event_type` | `OutboxEventType` |
| `payload` | 원본 이벤트 레코드를 JSON 직렬화한 값 |
| `occurred_at` | 생성 시각 |
| `published_at` | (임시, 064) NULL이면 미발행 — `OutboxPollingScheduler` 폴링 대상. `idx_outbox_event_unpublished`(부분 인덱스) |

### `inbox_event` (changelog 061, 063 failure_reason, 112 lease_until)

| 컬럼 | 설명 |
|---|---|
| `event_id` | UUID, unique — 중복 실행 방지 키 |
| `event_type` | `OutboxEventType` |
| `payload` | 재실행 시 그대로 재구성해 쓰는 원본 JSON |
| `status` | `RECEIVED`/`DONE`/`FAILED`/`IGNORED`(`InboxEventStatus`) |
| `lease_until` | 처리권 만료 시각. NULL(컬럼 추가 전 행)은 만료로 취급 |
| `failure_reason` | 실패마다 갱신. 지급요청은 DLQ 사유 앞에 기존 사유를 이어붙임 |

## 테스트 범위

| 대상 | 테스트 | 방식 |
|---|---|---|
| `InboxEventRepository` upsert(`tryBeginProcessing` 등)·커서 조회 | `InboxEventRepositoryTest`, `InboxEventAdvanceRepositoryTest` | 실제 Postgres(`@DataJpaTest`, `Replace.NONE`) — `ON CONFLICT ... WHERE` 조건은 Mockito로 검증 불가 |
| `RabbitMqManager` 타입별 분기·배치·markFailed | `RabbitMqManagerTest` | Mockito |
| 정산 지급요청·알림 관련 분기 | `RabbitMqManagerSettlementAlarmTest` | Mockito |
| DLQ 헤더 우선 해석·quorum 큐 선언 | `RabbitMqManagerDeliveryLimitTest`(Mockito), `RabbitMqManagerDeadLetterIntegrationTest`(실제 RabbitMQ) | |
| 중복 전달 통합 동작 | `OutboxDuplicateDeliveryIntegrationTest` | 실제 RabbitMQ |
| `OutboxQueue` 정적 배정 검증 | `OutboxQueueTest` | 단위 |
| `InboxEventService.retry`/`acknowledge` 판단 로직 | `InboxEventServiceRetryTest` | Mockito(`RabbitMqManager` mock) |
| `InboxEventService.getDetail` 조회/payload 파싱 | `InboxEventServiceTest` | `@DataJpaTest` |
| `OutboxPollingScheduler` | `OutboxPollingSchedulerTest` | Mockito |
| 멈춘 RECEIVED 정리 배치 | `StalledInboxEventJobIntegrationTest` | 실제 Postgres |
| `OutboxCdcEngine`(Debezium 엔진 자체) | 자동화 테스트 제외(`@Profile("!test")`, 로컬 test DB에 `wal_level=logical` 없음) | 수동: 회원 수정 API → `outbox_event` insert → RabbitMQ 큐 메시지 확인 → `inbox_event` DONE → 부수효과 확인 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `outbox/OutboxEvent.java` | outbox 엔티티(`published_at` 포함) |
| `outbox/OutboxEventType.java` | 소비측 분기 타입(22종) |
| `outbox/OutboxEventPublisher.java` | 발행 창구(§1) |
| `outbox/OutboxCdcMessage.java` | RabbitMQ wire format(CDC/폴링 공용) |
| `outbox/InboxEvent.java` | inbox 엔티티, `assertRetryable`/`assertIgnorable` |
| `outbox/InboxEventStatus.java` | `RECEIVED`/`DONE`/`FAILED`/`IGNORED` |
| `outbox/repository/OutboxEventRepository.java` | JPA — 폴링 조회(`findByPublishedAtIsNullOrderByIdAsc`), DLQ 복구(`findByEventId`) |
| `outbox/repository/InboxEventRepository.java` | 처리권 upsert·완료/실패 표시(JdbcTemplate, §4) |
| `outbox/repository/InboxEventJpaRepository.java` | 관리자 조회·`ignoreIfStopped` |
| `outbox/repository/InboxEventAdvanceRepository.java` | 관리자 목록 커서 조회(QueryDSL) |
| `outbox/service/InboxEventService.java` | 관리자 재실행/확인 창구(§6) |
| `outbox/port/OutboxPort.java`, `outbox/adapter/OutboxPersistenceAdapter.java` | out port·구현 |
| `outbox/port/OutboxEventRetrier.java` | `RabbitMqManager.retryOutboxEvent`의 도메인 쪽 인터페이스 |
| `outbox/exception/UnsupportedInboxEventRetryException.java`, `InvalidInboxEventStatusTransitionException.java` | 재실행/확인 거부 예외 |
| `outbox/cdc/OutboxPollingScheduler.java`(app) | 임시 폴링 발행(§2) |
| `outbox/cdc/OutboxCdcEngine.java`(infra) | Debezium 엔진(전체 주석, §11) |
| `outbox/batch/StalledInboxEventBatchConfig.java`, `StalledInboxEventPartitioner.java`, `StalledInboxEventScheduler.java`(app) | 멈춘 RECEIVED 정리 배치(§8) |
| `config/mq/OutboxQueue.java` | 타입→큐 배정(§3) |
| `config/mq/MqConstants.java` | 교환기/큐 이름/전달 한도/DLQ 헤더 키 상수 |
| `config/mq/RabbitMqManager.java` | 큐 선언, 소비 분기(§4·§5·§7·§10) |
| `member/service/MemberCacheRefresher.java` | 회원 캐시 즉시 갱신(§9-1) |
| `s3file/controller/R2WebhookController.java`, `s3file/service/R2UploadVerificationPublisher.java`, `config/mq/UploadVerificationMqConfig.java` | R2 업로드 완료 웹훅(§9-2) |
| `fcm/service/FcmNotificationSender.java` | 알림 발송(실패 시 inbox FAILED로만 남김, 직접 DLQ 발행 없음) |
| `db/changelog/changes/061-add-outbox-inbox-tables.sql` | `outbox_event`/`inbox_event` 테이블 생성 |
| `db/changelog/changes/063-add-failure-tracking-to-inbox-event.sql` | `inbox_event.failure_reason` |
| `db/changelog/changes/064-add-published-at-to-outbox-event.sql` | `outbox_event.published_at` + 부분 인덱스 |
| `db/changelog/changes/112-add-inbox-event-lease-until.sql` | `inbox_event.lease_until` |
