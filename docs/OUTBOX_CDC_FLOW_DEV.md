# Outbox → CDC(Debezium) → RabbitMQ → Inbox 흐름

> 파일 위치: `docs/OUTBOX_CDC_FLOW_DEV.md`
> 관련 문서: [`docs/SETTLEMENT_FLOW.md`](SETTLEMENT_FLOW.md)(REQUIRES_NEW 커밋 후 발행 패턴의 선례)

> **임시 — CDC가 지금은 꺼져 있고 폴링으로 대체됨(task.md, `fix/cdcToDataPollingTemp` 브랜치):**
> 아래 "CDC — `OutboxCdcEngine`" 절이 설명하는 Debezium 임베디드 엔진은 현재 전체가 주석 처리돼
> 있고, 대신 `OutboxPollingScheduler`가 30초마다 `outbox_event` 테이블을 직접 폴링해 같은
> `outboxEventQueue`로 발행한다 — 카테고리/공연 단위로 나눌 대상이 없고 가벼운 작업이라 Spring
> Batch Job/Step 없이 `@Transactional` 메서드 하나가 조회/발행/표시를 전부 겸한다(30초 주기로
> 매번 새 Job을 런칭하면 배치 메타데이터만 쌓이는 비용이 더 이상 크기 때문).
> 소비측(`RabbitMqManager`)·발행측(`OutboxEventPublisher`)·wire format(`OutboxCdcMessage`)은
> 전혀 바뀌지 않았다 — 이 문서 나머지 절은 그대로 유효하다. 폴링은 CDC와 달리 "이미 발행했는지"를
> 알 방법이 없어(WAL을 순서대로 한 번만 읽는 CDC와 달리 테이블을 반복 조회) `outbox_event`에
> `published_at` 컬럼을 추가했다(마이그레이션 064) — NULL인 row만 폴링 대상이고 발행 성공 시 채운다.
> 관련 `cdc.*` 설정(`application-dev.yaml`)/`CDC_*` 환경변수(`docker-compose.yml`)는 지우지 않고
> 주석 처리만 해뒀다. 되돌릴 때 할 일: `OutboxCdcEngine`/`cdc.*`/`CDC_*` 주석 해제 +
> `OutboxPollingScheduler`/`OutboxEvent.publishedAt` 제거(TODO.md 참고).

## 개요

`event/EventController`에 모여 있던 5개의 `@TransactionalEventListener(phase = AFTER_COMMIT)`
리스너(회원 탈퇴/수정 → MQ 발행, 가입반려 → 메일 발송, 점검공지 → Redis 캐시 무효화)는
**DB 트랜잭션과 분리된 로직**이었다 — 도메인 트랜잭션은 커밋됐는데 그 직후 in-process 리스너가
실행되기 전에 앱이 죽으면(배포 중 재시작, OOM 등) 이벤트가 영영 사라진다. 재시도/DLX 안전망은
"리스너가 일단 실행된 이후"부터만 작동하고, 커밋~리스너 실행 사이의 gap 자체는 보호되지 않았다.

Outbox 패턴으로 이 gap을 없앤다:

1. 프로듀서는 도메인 변경과 **같은 트랜잭션**으로 `outbox_event` 테이블에 이벤트를 적재한다
   (`OutboxEventPublisher`). REQUIRES_NEW 같은 별도 전파가 필요 없다 — 아래 3번 때문이다.
2. Debezium embedded engine이 Postgres 로지컬 복제(WAL, pgoutput 플러그인)로 `outbox_event`
   테이블을 직접 구독한다(`OutboxCdcEngine`). **커밋된 WAL만** 보이므로, 커밋이 곧 "이 이벤트는
   언젠가 반드시 발행된다"는 보장이 된다 — 트랜잭션이 롤백되면 WAL에 아예 나타나지 않는다.
3. 캡처된 row를 RabbitMQ(`outboxEventQueue`)로 발행한다. RabbitMQ 발행이 실패하면 CDC 엔진이
   멈추고(오프셋 미커밋), 재시작 시 마지막으로 커밋된 지점부터 다시 읽는다 — at-least-once.
4. 소비측(`RabbitMqManager`)은 `inbox_event` 테이블에 이벤트 id 기준 원자적 upsert로 기록한 뒤
   (중복 실행 방지) 이벤트 타입별로 분기 처리한다 — 처리에 실패하면 그 자리에서 `inbox_event`를
   FAILED로 남기고, 관리자가 `InboxEventService`(관리자 API)로 조회/재실행/확인할 수 있다.

**큐는 처리 성격별로 나뉜다(`OutboxQueue`, 큐 이름 `outbox.<상수명>`).** 발행측은 라우팅 키를
`MqConstants.outboxQueueName(type)`으로 정하고, 소비측은 큐마다 컨테이너(평소 컨슈머 1개, 밀리면 최대 3개)를 띄워 같은
처리 로직(`processOutboxBatch`)으로 소비한다.

| 큐 | 이벤트 타입 | 수신 단위 |
|---|---|---|
| `outbox.INICIS` | `PLATFORM_PARTNER_REGISTER`/`UPDATE`/`CONTACT_SYNC`, `SETTLEMENT_TRANSFER` | 1건씩 (단건 리스너, prefetch 10) |
| `outbox.MEMBER` | `MEMBER_UPDATE`(회원 캐시 무효화), `MEMBER_DELETE` | 1건씩 (단건 리스너, prefetch 10) |
| `outbox.CACHE` | `MAINTENANCE_REDIS_EVICT`, `PERFORMANCE_DETAIL_CACHE_EVICT`, `CONSENT_DOCUMENT_CACHE_EVICT`, `URGENT_NOTICE_CACHE_EVICT`, `PERFORMANCE_AUTOCOMPLETE_SYNC` | 최대 15건 묶음 |
| `outbox.NOTIFICATION` | FCM 알림 2종(`TICKET_NOTIFICATION`, `PERFORMANCE_NOTICE_NOTIFICATION` — 발송 경로가 같아 큐 하나로 묶음) | 1건씩 (단건 리스너, prefetch 10) |
| `outbox.USER_LOG` | `USER_LOG_BATCH`(현재 발행), `USER_LOG`(묶음 적재 전 행) | 최대 15건 묶음, 적재와 DONE 표시를 한 트랜잭션으로 |
| 그 외 타입별 1개 (`outbox.<타입명>`) | 메일 2종, Slack 3종(`INQUIRY_CREATED_SLACK`/`CREATOR_WHITELIST_BYPASS_SLACK`/`PAYMENT_WEBHOOK_REORDER_SLACK`) | 최대 15건 묶음 |
| `outbox.R2_OBJECT_UPLOAD`(legacy) | `R2_OBJECT_UPLOAD` | 더 이상 발행되지 않는다 — R2 업로드 완료 웹훅은 이제 outbox 없이 `r2.uploadVerification` 큐로 직접 발행한다(위 "R2 업로드 완료 웹훅 — outbox를 거치지 않는 예외" 참고). API 서버는 이 큐에 컨슈머를 띄우지 않으며(`OutboxQueue.isConsumedByImageWorker`), 전환 전 적재분·관리자 재실행만 `RabbitMqManager.processByType`으로 처리된다 |

FCM 알림은 이벤트 하나가 수신자 한 명이다 — 발행 시점에 이미 제목·본문·수신자까지 완성해 적재하므로
(`AlarmNotificationEvent`), 소비측은 수신자를 다시 추리지 않는다. 1건씩 받아 이벤트마다 DONE/FAILED를
따로 남기고, 실패해도 inbox가 DONE이 될 때까지 다시 보낸다(아래 "알림 — 읽음까지 재시도").

사용자 로그는 bulk insert가 upsert가 아니라, 삽입이 커밋된 뒤 DONE 표시가 실패하면 재시도 때 같은 로그가 또 들어간다.
그래서 `DONE_IN_SAME_TRANSACTION_TYPES`(USER_LOG, USER_LOG_BATCH)는 `bulkInsert`와 `markDone`을 한 트랜잭션으로
묶는다(둘 다 같은 DataSource의 JdbcTemplate). 어느 쪽이 실패해도 삽입까지 롤백되고 FAILED로 남는다.
 옛 단일 큐 `outboxEventQueue`(`MqConstants.LEGACY_OUTBOX_EVENT_QUEUE`)는 배포 전에 쌓인 메시지를 비우는
용도로만 소비가 남아 있다(TODO.md). 그 외 `outbox.*` 큐는 모두 quorum 큐로 선언되어 브로커가 전달
횟수를 직접 센다(아래 "outbox 큐 — quorum + 전달 한도, DLQ 식별 헤더" 참고).

```
com.yeogong.demo.outbox.OutboxEvent               outbox_event 엔티티(eventId/eventType/payload/occurredAt) — 일반 @Transactional 메서드 안에서 save()
com.yeogong.demo.outbox.OutboxEventType           소비측이 분기하는 이벤트 타입(아래 "소비측 분기" 참고)
com.yeogong.demo.outbox.OutboxEventRepository     JpaRepository — CDC가 WAL을 직접 읽으므로 조회는 쓰지 않음
com.yeogong.demo.outbox.OutboxEventPublisher      프로듀서가 쓰는 발행 창구 — ApplicationEventPublisher.publishEvent(...) 자리를 대신함
com.yeogong.demo.outbox.OutboxCdcEngine           Debezium embedded engine wiring — WAL 캡처 → OutboxCdcMessage → RabbitMQ 발행 (임시로 전체 주석 처리, 위 안내 참고)
com.yeogong.demo.outbox.OutboxPollingScheduler    임시(폴링 대체) — 30초 cron, outbox_event 직접 폴링 → OutboxCdcMessage → RabbitMQ 발행(Batch Job/Step 없이 @Transactional 메서드 하나), biz-id/event-type 헤더 동반
com.yeogong.demo.outbox.OutboxCdcMessage          RabbitMQ wire format(eventId/eventType/payload/occurredAt) — CDC/폴링 공용
com.yeogong.demo.outbox.InboxEvent                inbox_event 엔티티 — 관리자 조회(findById)/조작(ignore())에서만 JPA로 직접 다룸
com.yeogong.demo.outbox.InboxEventStatus          RECEIVED(진행 중)/DONE(성공, 종결)/FAILED(실패, 재시도 시 재처리 허용)/IGNORED(관리자 확인, 종결)
com.yeogong.demo.outbox.InboxEventRepository      처리권(lease) upsert(tryBeginProcessing/tryAcquireForRetry) + markDone/markFailed/recordDirectFailure — JdbcTemplate 기반(핫패스)
com.yeogong.demo.outbox.InboxEventJpaRepository   관리자 조회(findById)용 JpaRepository
com.yeogong.demo.outbox.InboxEventAdvanceRepository  관리자 목록 조회(커서 페이지네이션) — QueryDSL
com.yeogong.demo.outbox.InboxEventService         관리자 조회/재실행/확인 창구 — 옛 FailedEventService를 완전히 대체
com.yeogong.demo.config.MqConstants               OUTBOX_EVENT_EXCHANGE, 타입별 큐 이름(outboxQueueName), 옛 단일 큐 이름, 전달 한도(OUTBOX_QUEUE_DELIVERY_LIMIT), DLQ 식별 헤더 키(BIZ_ID_HEADER/EVENT_TYPE_HEADER)
com.yeogong.demo.config.RabbitMqManager           outboxEventSetting()/processOutboxBatch/processByType/retryOutboxEvent — 소비측 분기 로직. createOutboxQueue — quorum 큐 선언. recordFailedMessage/recordDeadLetteredOutboxEvent — DLQ 메시지 식별·FAILED 확정
db/changelog/changes/059-add-outbox-inbox-tables.sql  outbox_event/inbox_event 테이블, 각 event_id UNIQUE 인덱스
db/changelog/changes/061-add-failure-tracking-to-inbox-event.sql  inbox_event.failure_reason 컬럼(failed_event 흡수용)
```

## 설계 원칙 — DB 트랜잭션에는 순수 DB 작업만 남기고, 외부 API 호출은 이 파이프라인에 태운다

처음엔 "커밋 후에만 실행돼야 하는 부수효과"(메일 발송, 캐시 무효화 등)를 옮기는 용도로 시작했지만,
이후 **DB 트랜잭션 안에서 외부 API(HTTP)를 동기 호출하던 코드**도 같은 문제(외부 API 장애/지연이
그대로 우리 DB 트랜잭션을 막고, 실패 시 이미 유효한 DB 쓰기까지 롤백됨)를 겪고 있어 같은
파이프라인으로 옮기는 원칙으로 넓혔다 — `BusinessAuthService.submit()`/`update()`(PortOne 파트너
등록/수정)와 `InquiryService.createWithWriter()`(관리자 Slack 알림)가 사례다(아래
"PLATFORM_PARTNER_REGISTER/UPDATE", "INQUIRY_CREATED_SLACK" 참고).

더 나아가, **애초에 짝을 이루는 DB 트랜잭션이 없는 순수 MQ 프로듀서**(AOP advice, 웹훅 컨트롤러,
`REQUIRES_NEW`로 커밋 순서를 우회하던 배치 서비스)도 outbox로 옮겼다 — 원자성 보장이 목적이
아니라, ①모든 이벤트가 outbox를 거치며 동일한 방식으로 `event_id`(UUID)를 얻고 ②RabbitMQ 발행
자체의 내구성이 outbox insert(Postgres 커밋) 수준으로 올라가기 때문이다(아래 "원래 DB 트랜잭션이
없던 프로듀서" 절 참고). 그 결과 지금은 **이 앱의 RabbitMQ 발행은 거의 전부 outbox를 거친다** —
DLQ에 도달하는 메시지는 대부분 `inbox_event.event_id` 하나로 귀결되고, `failed_event` 테이블 없이
`inbox_event` 하나로 관리자 조회/재실행까지 가능해졌다(아래 "failed_event → inbox_event 통합"
절 참고). 유일한 예외는 R2 업로드 완료 웹훅이다 — 아래 "outbox를 거치지 않는 예외" 참고.

새 흐름을 추가할 때 기준: **"이 트랜잭션이 실패해도 되돌릴 수 있는 순수 DB 쓰기"만 원래 트랜잭션에
남기고, "실패하면 외부 시스템에 문의/재시도가 필요한 호출"이나 "MQ로 나가는 모든 발행"은 outbox
이벤트로 적재해 이 파이프라인의 소비측(`RabbitMqManager.processByType`)에서 처리한다.** 단, 모든
외부 API 호출이 이 대상은 아니다 — 조회 결과 자체가 곧바로 응답에 필요한 케이스(예: `IdentityVerificationService.
verifyIdentity`의 PortOne 본인인증 조회, `PaymentService`의 결제 승인/취소)는 비동기로
미룰 수 없으므로 그대로 둔다. 응답 계약이 바뀌는 결정(동기 200 → PENDING 상태 + 비동기 확정)은
반드시 사전에 사용자와 확인한다.

---

## 회원 캐시 즉시 갱신 — outbox를 거치지 않는 경로

회원 정보를 바꾸는 서비스(`MemberService`, `AdminService`, `InquiryService`, `MailService`,
`BusinessAuthService`, `BusinessAuthWriteService`, `MemberAdvanceRepository`, `IdentityVerificationService`)는
`MEMBER_UPDATE` outbox 대신 `MemberCacheRefresher.refreshAfterCommit(memberId)`를 호출한다.

```
회원 변경 트랜잭션 (@Transactional)
        │
        ▼
MemberCacheRefresher.refreshAfterCommit(memberId)
  ├─ 트랜잭션 동기화 활성 → afterCommit 콜백으로 등록
  └─ 비활성 → 즉시 실행
        │
        ▼  [커밋 이후]
┌─ 새 읽기 전용 트랜잭션 (REQUIRES_NEW) ─────────────────────────────┐
│  MemberRepository.findById(memberId)   ← DB 커밋된 최신 값           │
│    ├─ 없음 → RedisUserInfoService.evictMemberInfo(memberId)        │
│    └─ 있음 → RedisUserInfoService.setRedisUserInfo(memberId, Member JSON)│
└──────────────────────────────────────────────────────────────────┘
  └─ 예외 → evictMemberInfo(memberId)  (다음 요청에서 JwtAuthFilter가 DB로 다시 채움)
```

**관련 컴포넌트**
- `MemberCacheRefresher` — 커밋 직후 Redis 회원 캐시를 갱신(실패 시 삭제)하는 서비스
- `JwtAuthFilter.getMemberInfo` — 캐시 미스 시 DB에서 읽어 캐시를 다시 채우는 쪽
- `MemberService.readMeService`/`AdvancePerformanceRepository.getRecommendPerformance` — DB 재조회 없이 이 캐시 값을 그대로 쓰는 조회

---

## R2 업로드 완료 웹훅 — outbox를 거치지 않는 예외

`R2WebhookController.handleObjectEvent()`는 outbox를 거치지 않고 업로드 검증 큐(`r2.uploadVerification`)에
직접 발행한다. 이 웹훅에는 **함께 커밋할 DB 변경이 없다** — outbox가 주는 핵심 보장("도메인 변경과
같은 트랜잭션으로 커밋되어, 그 트랜잭션이 커밋됐다면 이벤트도 반드시 나간다")은 짝을 이루는 DB
쓰기가 있을 때만 의미가 있는데, 이 웹훅은 서명 검증 후 바로 MQ 발행만 하고 끝나기 때문이다.

```
R2WebhookController.handleObjectEvent()
        │
        ▼
R2UploadVerificationPublisher.publish(event)
  rabbitTemplate.convertAndSend("", "r2.uploadVerification", event, correlation)
        │
        ▼
correlation.getFuture().get(5, SECONDS)   ← 브로커 publisher confirm을 동기로 대기
  ├─ ack 못 받음/타임아웃/returned(라우팅 실패) → IllegalStateException → 웹훅 500 (보낸 쪽이 재전송)
  └─ ack → 웹훅 200
```

outbox insert 대신 **브로커의 publisher confirm을 동기로 기다려 발행 실패를 즉시 호출자(웹훅)에게
알리는 방식**으로 같은 수준의 안전성을 얻는다 — outbox처럼 "커밋됐으니 언젠가 반드시 나간다"가
아니라 "지금 못 나갔으면 바로 실패를 알려 재시도를 유도한다" 쪽이다. 이 큐는 `inbox_event` 처리권도
쓰지 않는다 — 소비측(`R2UploadVerificationListener`, `docs/S3_UPLOAD_FLOW_DEV.md` §3-1)이 같은
key를 다시 받아도 같은 값으로 덮어쓰므로 중복 전달 자체가 안전해 inbox 수준의 중복 실행 방지가
필요 없다.

**관련 컴포넌트**
- `R2UploadVerificationPublisher` — outbox 없이 큐에 직접 발행, publisher confirm 동기 대기
- `UploadVerificationMqConfig` — `r2.uploadVerification` quorum 큐 선언 + 전용 컨슈머(prefetch 1·동시성 1), DLX 없음(재시도 소진 시 폐기)
- `R2UploadVerificationListener` — 큐 소비, `docs/S3_UPLOAD_FLOW_DEV.md` §3-1 참고
- 옛 `outbox.R2_OBJECT_UPLOAD` 큐(아래 표의 레거시 행)는 이 전환 전에 적재된 메시지와 관리자 재실행만 남은 legacy 경로다 — 새 웹훅 호출은 더 이상 이 타입을 발행하지 않는다

---

## 발행 측 — `OutboxEventPublisher`

프로듀서(`MemberService`, `BusinessAuthService`, `MemberAdvanceRepository`, `MailService`,
`InquiryService`, `NoticeService`, `UserLogAop`,
`SettlementCreationService`, `PerformanceUpdateService`)는 기존에 `ApplicationEventPublisher.publishEvent(new XxxEvent(...))`를
호출하던 자리(또는 `rabbitTemplate.convertAndSend(...)`를 직접 호출하던 자리)에 그대로

```java
outboxEventPublisher.publish(OutboxEventType.MEMBER_DELETE, new UserDelEvent(member.getId(), markPartnerWithdrawn));
```

를 호출한다. 도메인 변경과 같은 `@Transactional` 메서드 안에서 호출하는 프로듀서(대부분)는
`outbox_event` insert가 그 트랜잭션과 정확히 같이 커밋/롤백된다. 짝을 이루는 트랜잭션이 없는
프로듀서(`UserLogAop`)는 `outboxEventPublisher.publish(...)` 호출 자체가
Spring Data JPA 리포지토리의 기본 `@Transactional`(개별 `save()` 호출마다 자체 트랜잭션)로
독립적으로 커밋된다. `R2WebhookController`도 짝을 이루는 트랜잭션이 없는 프로듀서였지만, 지금은
outbox를 완전히 거치지 않는다(위 "R2 업로드 완료 웹훅 — outbox를 거치지 않는 예외" 참고).

이벤트 페이로드로 쓰이는 레코드(`UserDelEvent`, `MemberUpdateEvent`,
`MemberRejectedMailEvent`, `MaintenanceRedisEvictEvent`, `PlatformPartnerRegistrationEvent`,
`InquiryCreatedSlackEvent`, `PerformanceDetailCacheEvictEvent`)는 전부 `event/event` 패키지에
모여 있다 — outbox 도입을 계기로
`UserDelEvent`/`MemberUpdateEvent` 두 개는 class에서 record로 바꿨다(둘 다 그동안 순수
in-process 이벤트라 Jackson 직렬화를 거친 적이 없었는데, 이제 JSON payload로 왕복해야 하므로).
`UserLog`/`R2ObjectUploadEvent`/`MemberMqEvent`는 원래 MQ 이벤트로 쓰던 기존 타입을 payload로 그대로
재사용한다 — 예전엔 DLQ 기록을 위해 전부 `DeadLetterDescribable`(dlqEventType/dlqTarget/dlqDescription)을
구현했는데, `failed_event`가 사라지면서 그 인터페이스 자체를 삭제했고 이 3개 타입은 순수 payload/파라미터
객체로 되돌아갔다. `TICKET_NOTIFICATION`/`PERFORMANCE_NOTICE_NOTIFICATION`의 payload는
`AlarmNotificationEvent`(수신자·제목·본문·출처) — 수신자 단위로 나뉜 뒤로는 알림 종류와 무관하게 공용이다
(`ALARM_HISTORY_FLOW_DEV.md` 참고).

`PlatformPartnerRegistrationEvent`(businessAuthId/memberId/partnerName)는 계좌번호·생년월일·
예금주명을 싣지 않는다 — 소비측이 businessAuthId/memberId로 `BusinessAuth`/`Member`를 다시
조회해 최신 값을 쓴다(그 사이 값이 바뀌었을 가능성에 최신 데이터로 대응하는, `MemberUpdateEvent`
소비측과 같은 "재조회" 철학). `InquiryCreatedSlackEvent`는 반대로 필요한 값(작성자 닉네임/이메일,
문의 제목 등)을 전부 스냅샷으로 싣는다 — Slack 알림은 "발행 시점 기준 사실"을 그대로 보여주면
충분하고 재조회할 이유가 없기 때문이다.

## CDC — `OutboxCdcEngine`

Debezium embedded engine(별도 Kafka/Debezium 서버 없이 앱 프로세스 안에서 단일 스레드로 실행)을
사용한다. 커넥터 설정의 핵심 선택:

- **`plugin.name=pgoutput`** — Postgres 10+ 표준 내장 로지컬 디코딩 플러그인. `wal2json` 같은 별도
  익스텐션 설치가 필요 없다. DB는 지금 Supabase지만 나중에 다른 클라우드 Postgres로 옮길 수 있다고
  확인했으므로, 프로바이더 종속 기능 없이 표준 기능만 쓰는 쪽을 택했다.
- **`slot.name=outbox_cdc_slot`, `publication.name=outbox_cdc_publication`** — 자체 이름을 쓴다.
  Supabase가 내장 제공하는 `supabase_realtime` publication 등에 얹지 않는다 — 프로바이더를 옮기면
  이 publication/slot을 새 인스턴스에 다시 만들면 그만이고, 기존 것과 얽힐 일이 없다.
- **`table.include.list=public.outbox_event`** — 오직 이 테이블만 캡처한다. 다른 테이블 WAL 변경은
  전혀 건드리지 않아 위험 반경이 outbox insert 이벤트로 좁혀진다.
- **`snapshot.mode=no_data`** — `outbox_event`는 큐 성격의 테이블이라 기존 row를 백필할 필요가
  없다. 연결 시점 이후 새로 커밋되는 row만 스트리밍하고, 초기 풀스캔은 하지 않는다.
- **`time.precision.mode=connect`** — TIMESTAMP 컬럼을 항상 epoch millis(Long)로 직렬화하도록
  고정한다. 기본값(`adaptive`)은 컬럼 선언 정밀도에 따라 milli/micro 단위가 갈려 파싱이
  불안정해진다.
- **오프셋은 파일 저장(`FileOffsetBackingStore`)** — 배포가 단일 서버 SSH + `docker compose
  down/up`(named volume은 유지됨)이라, `rabbitmq_data`와 동일한 방식으로 새 named volume
  (`debezium_offset_data`, `docker-compose.yml`)에 얹었다. 여러 서버로 수평 확장하게 되면 이
  가정이 깨지므로 그때는 JDBC 기반 오프셋 스토어 등으로 바꿔야 한다.

`handleChangeEvent`는 캡처된 row의 `after` 필드에서 `event_id`/`event_type`/`payload`/
`occurred_at`을 꺼내 `OutboxCdcMessage`로 만들고 RabbitMQ로 발행한다. 이 메서드가 예외를
던지면(JSON 파싱 실패, RabbitMQ 발행 실패 등) **일부러 흡수하지 않는다** — Debezium 엔진이
멈추고, 상위 supervisor가 5초 후 새 엔진으로 재시작한다. 재시작하면 마지막으로 커밋된 오프셋부터
다시 읽으므로 이 레코드도 다시 처리된다(at-least-once) — 조용히 건너뛰어 이벤트가 유실되는
것보다 안전하다.

`@Profile("!test")`로 test 프로파일에서는 아예 뜨지 않는다 — 로컬 test DB(`application-test.yaml`,
이 저장소엔 커밋되지 않음)는 `wal_level=logical`이 설정돼 있지 않고, 이 계층 자체가 자동화 테스트
대상도 아니다(아래 "테스트 범위" 참고).

## Inbox — 처리권(lease) 기반 중복 실행 방지 + 실패 추적

```
메시지 수신 (outbox.<큐> — OutboxQueue)
        │
        ▼
InboxEventRepository.tryBeginProcessing(eventId, ...)   ← INSERT ... ON CONFLICT DO UPDATE ... RETURNING
  ├─ 처음 보는 id                         → RECEIVED + lease_until = now()+5분 insert → 진행
  ├─ FAILED                               → RECEIVED + 새 lease → 진행(재시도)
  ├─ RECEIVED, lease 만료(또는 NULL)       → 새 lease → 진행(죽은 소비자 회수)
  └─ DONE / IGNORED / RECEIVED(lease 유효) → RETURNING 비어 있음 → 스킵(ack)
        │
        ▼
RabbitMqManager.processByType(...)
  ├─ 성공 → InboxEventRepository.markDone      (status=DONE, lease_until=NULL)
  └─ 실패 → InboxEventRepository.markFailed    (status=FAILED, failure_reason, lease_until=NULL) → 예외 전파(재시도 → DLQ)
  └─ 처리권 획득·완료 표시 중 예외 → RabbitMqManager.releaseUnsettled
       └─ 처리권을 잡았지만 DONE/FAILED를 못 남긴 이벤트 전부 markFailed → 예외 전파
          (이것마저 실패하면 처리권 만료 뒤 관리자 재실행·확인 처리)

[관리자 재실행] InboxEventService.retry → RabbitMqManager.retryOutboxEvent
        │
        ▼
InboxEventRepository.tryAcquireForRetry(eventId)   ← FAILED 또는 처리권 만료 RECEIVED일 때만 RECEIVED + lease
  └─ 못 잡으면(처리 중·이미 끝남) UnsupportedInboxEventRetryException(400)

[관리자 확인] InboxEventService.acknowledge
        │
        ▼
InboxEventJpaRepository.ignoreIfStopped(id)   ← FAILED 또는 처리권 만료 RECEIVED → IGNORED
  └─ 0건(처리 중) → InvalidInboxEventStatusTransitionException(400)
```

**관련 컴포넌트**
- `InboxEventRepository` — 처리권 upsert·완료/실패 표시(JdbcTemplate)
- `inbox_event.lease_until` — 처리권 만료 시각(changelog 112), NULL(컬럼 추가 전 행)은 만료로 취급
- 처리 도중 소비자가 죽고 처리권이 남은 사이 재전달이 오면 건너뛰어 RECEIVED로 멈춘다 — 매일 03시 정리 배치(`stalledInboxEventJob`)가 FAILED로 바꾸고, 그 전이라도 관리자가 `leaseUntil`이 지난 건을 재실행·확인 처리할 수 있다

## 소비측 분기 — `RabbitMqManager`

각 outbox 큐의 컨슈머가 다음 순서로 처리한다(`processOutboxBatch`). 1건씩 받는 큐는 단건 리스너가 메시지 하나를 넘긴다:

1. 수신한 배치(최대 15개 raw 메시지)의 각 이벤트에 `tryBeginProcessing`을 호출해 중복 전달을
   거른다.
2. 살아남은 이벤트를 `OutboxEventType`별로 묶는다(`LinkedHashMap`으로 순서 보존).
3. `dispatchOutboxEventType`가 타입별로 처리한다.
   - 외부 API로 상태를 바꾸는 타입(`PER_EVENT_TYPES`: `MEMBER_DELETE`, `PLATFORM_PARTNER_*`, `SETTLEMENT_TRANSFER`,
     메일 2종, Slack 2종): 이벤트마다 `processByType`를 따로 호출해 이벤트별로 `markDone`/`markFailed`.
   - 그 외(DB 갱신 위주, 캐시 무효화, FCM 발송): 묶음 전체를 `processByType` 한 번으로 처리하고 전원 `markDone` 또는
     전원 `markFailed`.
   - 실패가 있으면 나머지(다른 이벤트·다른 타입)를 끝까지 처리한 뒤 첫 예외를 던진다(배치 재시도/DLX). 재시도 때
     DONE은 스킵되고 FAILED만 다시 처리된다.

`processByType`의 분기(옛 `EventController`의 5개 메서드 바디 + 이후 outbox로 옮겨진 모든
프로듀서의 다운스트림 처리 로직이 전부 여기 모여 있다):

- `MEMBER_UPDATE` → `RedisUserInfoService.evictMemberInfo`로 회원 캐시를 지운다(다시 채우는 건 다음 요청의
  `JwtAuthFilter`).
- `MEMBER_DELETE` → `processMemberEvent`(공연 정리/Redis 로그아웃/OAuth unlink/
  이니시스 파트너 탈퇴 표시)를 이벤트마다 직접 호출한다. 이 로직 자체(재시도·idempotency 근거)는 전혀
  건드리지 않았다 — 옛 `EventController.delUserInfo`/`updateUserInfo`가 하던 일을 그대로
  재현한 것뿐이고, 예전엔 이 사이에 `memberEventQueue`로의 forward 홉이 있었지만 지금은 없다.
- `MEMBER_REJECTED_MAIL` → `MailService`를 직접 호출해 메일을 보낸다.
- `TICKET_MAIL` → `MailService.sendTicketMail`로 예매 성공·취소 안내 메일을 보낸다(수신 동의 여부는 적재 시점에 이미 거름).
- `MAINTENANCE_REDIS_EVICT` → `MaintenanceRedisService.evictMaintenance`로 점검 캐시를 비운다.
- `URGENT_NOTICE_CACHE_EVICT` → `NoticeRedisService.evictUrgentNotice`로 긴급 공지 캐시를 비운다.
- `PERFORMANCE_AUTOCOMPLETE_SYNC` → `PerformanceAutoCompleteSyncService.sync(performanceId)`로 자동완성 문서를 upsert/remove한다.
- `PLATFORM_PARTNER_REGISTER`/`PLATFORM_PARTNER_UPDATE` → `BusinessAuthService.processRegistration`/
  `processUpdate`가 트랜잭션 밖에서 이니시스 AML 파트너 등록/수정(외부 API 호출)을 실행한다. 프로듀서는
  `BusinessAuthService.confirmVerification`(→ `BusinessAuthWriteService.applyVerifiedPartner` 트랜잭션).
  성공하면 `BusinessAuthWriteService.markRegistrationSuccess`(`markSuccess()` + `completeBusinessAuth()`),
  실패하면 `BusinessAuthWriteService.markFailed`로 `registrationStatus=FAIL`만 남기고 예외를 그대로
  전파해 재시도/DLX로 이어지게 한다. `BusinessAuthService.submit()`/`update()`가 이 두 타입을 처음 도입한 경위와
  `registrationStatus`(PENDING/SUCCESS/FAIL) 설계는 `BusinessAuthService`/`BusinessAuth`의 클래스
  Javadoc 참고 — DB 저장(`submit`/`update`)과 PortOne 호출(`processRegistration`/`processUpdate`)을
  분리한 첫 사례다("설계 원칙" 절 참고). `update()`의 재검증 분기는 outbox 발행 직전에
  `businessAuth.markPending()`을 호출해, 이전 SUCCESS/FAIL이 그대로 남아 응답에 낡은 상태가
  보이지 않게 한다.
- `INQUIRY_CREATED_SLACK` → `SlackService.createSlackMessage`로 관리자 Slack 알림을 보낸다
  (`InquiryService.createWithWriter()`가 이 패턴을 적용한 두 번째 사례 — Slack 웹훅이 동기 HTTP
  호출이라 문의 생성 트랜잭션을 막던 것을 분리했다). 메시지 조립(`buildInquirySlackMsg`)도 이제
  `InquiryService`가 아니라 여기(`RabbitMqManager`)에 있다 — 소비측은 `Inquiry`/`Member` 엔티티를
  다시 참조하지 않고 이벤트에 실려온 원시 값만으로 조립한다.
- `PAYMENT_WEBHOOK_REORDER_SLACK` → `SlackService.createSlackMessage`로 관리자 Slack 알림을 보낸다.
  `PaymentWebhookService`의 네 지점이 이 이벤트를 공유한다(`docs/TICKET_PURCHASE_FLOW_DEV.md` §4):
  `verifyPaidAfterFinalized`/`verifyCancelledAfterFailed`(§4-1a/§4-1b, 상태 불일치 의심 ERROR 로그와 함께),
  `handleTransactionPaid`의 PENDING 금액 불일치 분기와 `handleTransactionFailed`(둘 다 §6 PENDING 만료
  처리에 위임하기 전 관리자 안내용). 주문 상태는 바꾸지 않고 안내만 적재하므로 네 경우 모두 저위험이다.
  메시지 조립(`buildPaymentWebhookReorderSlackMsg`)은 `INQUIRY_CREATED_SLACK`과 같은 이유로
  `RabbitMqManager`에 있다 — 웹훅 타입·주문 상태 조합으로 제목·안내 문구만 나눠 조립한다.
- `TICKET_NOTIFICATION`/`PERFORMANCE_NOTICE_NOTIFICATION` → 1건씩 처리권을 잡으며 `alarm_history` 행을 함께
  만들고 `FcmNotificationSender.sendAlarm`으로 수신 회원의 세션 토큰 전부에 보낸다(위 "알림 — 읽음까지
  재시도"). 발행 지점·조건은 `ALARM_HISTORY_FLOW_DEV.md`, `TICKET_PURCHASE_FLOW_DEV.md` §4-2 참고 —
  도입 배경(왜 outbox로 옮겼는지)은 `PaymentTransactionService`의 `...AndNotify` wrapper들 클래스
  주석 참고.
- `USER_LOG` → 묶음 전체를 `userLogJdbcRepository.bulkInsert(logs)`로 한 번에 적재한다(배치
  bulk insert — 아래 참고). 적재와 inbox DONE 표시는 한 트랜잭션이다. `UserLogAop.logUserAction()`이 프로듀서 — `UserLog` 엔티티를 그대로
  payload로 재사용한다.
- `R2_OBJECT_UPLOAD`(legacy) → 더 이상 발행되지 않는 타입이다. API 서버는 이 타입의 전용 큐
  (`outbox.R2_OBJECT_UPLOAD`)에 컨슈머를 띄우지 않으므로 `processByType`의 이 분기는 옛 단일 큐
  (`outboxEventQueue`)에 남은 메시지와, 관리자가 `InboxEventService.retry`로 재실행하는 경우에만
  호출된다. 묶음 전체의 key를 모아 `s3Service.confirmUploads(keys)`로 `is_updated`만 세우고 파일
  내용은 검증하지 않는다. R2 업로드 완료 웹훅은 이제 이 타입을 발행하지 않고 outbox 없이
  `r2.uploadVerification` 큐로 직접 발행한다(위 "R2 업로드 완료 웹훅 — outbox를 거치지 않는 예외",
  실제 검증은 `docs/S3_UPLOAD_FLOW_DEV.md` §3-1 참고).
- `PERFORMANCE_DETAIL_CACHE_EVICT` → 이벤트마다 `performanceDetailCacheService.invalidate(performanceId)`를
  호출해 공개 상세 조회 L1(Caffeine) 캐시 엔트리를 지운다. `PerformanceUpdateService.update()`/
  `deletePerformance()`가 프로듀서 — 원래 도메인 변경과 같은 트랜잭션 안에서
  `performanceDetailCacheService.invalidate()`를 직접 동기 호출했는데, 다른 타입들과 같은 이유로
  outbox로 옮겼다(커밋 직후 실행되던 그 자리에서 앱이 죽으면 무효화가 유실되는 gap을 없앰). 배포가
  현재 단일 서버(`docker compose`)라 앱 프로세스가 항상 하나뿐이므로, `outboxEventQueue`의 경쟁
  소비자 구조(이벤트 하나를 인스턴스 하나만 받음)를 그대로 써도 문제가 없다 — 어느 컨슈머 스레드가
  받든 같은 프로세스의 싱글턴 `PerformanceDetailCacheService` 빈을 무효화한다. 나중에 여러 서버로
  수평 확장하게 되면, 서버마다 독립된 L1 캐시를 전부 무효화해야 하므로 이 타입만 별도의 팬아웃
  전달 방식으로 다시 바꿔야 한다(그 경우에도 inbox_event 기반 재시도 판단은 그대로 두고 전달
  방식만 바꾸는 쪽을 권장 — 별도 DLX/재시도 체계를 새로 만들 필요는 없다).

### 알림 — 읽음까지 재시도 (`TICKET_NOTIFICATION`, `PERFORMANCE_NOTICE_NOTIFICATION`)

FCM 알림 2종은 "한 번만 시도"가 아니다 — 처리권을 처음 잡는 순간 `alarm_history` 행을 만들고
(`InboxEventRepository.tryBeginAlarmProcessing`, `ALARM_HISTORY_FLOW_DEV.md` §3 참고), 기기는 푸시를
띄우기 전에 그 행의 읽음 여부를 서버에 물어 이미 읽은 알림이면 띄우지 않는다. 그래서 inbox가 DONE이
될 때까지 같은 메시지가 여러 번 재전달돼도 사용자에게는 한 번만 보이고, 재실행도 안전하다.

```
알림 이벤트 소비(1건씩)
   ├─ inbox 처리권 획득 + alarm_history 행 생성(최초 1회만, 이후 재시도는 ON CONFLICT로 스킵)
   │    — DONE이거나 처리 중이면 건너뜀
   ├─ FcmNotificationSender.sendAlarm — 수신자·세션 토큰 조회 → 500개씩 sendEach
   │    ├─ 토큰별 성공 → 집계
   │    ├─ 무효 토큰(UNREGISTERED/INVALID_ARGUMENT) → Redis에서 떼어냄
   │    ├─ 그 밖의 토큰별 실패 → 로그만 (다시 보내지 않음)
   │    └─ sendEach 호출 자체 실패 → 나머지 묶음까지 보낸 뒤 예외
   ├─ 성공(기기 1대 이상 수신) → inbox DONE
   └─ 예외 → inbox FAILED → 예외 전파(배치 재시도 → DLX) — 관리자도 재실행 가능(아래 표)
```

- 토큰 일부만 실패해도 이벤트는 DONE이다. FAILED는 sendEach 호출 자체 실패처럼 발송 단계가 예외로 끝난 경우다.
- sendEach 호출 자체 실패는 결과를 모으다 중단된 경우(인터럽트, SDK 내부 오류 등)라 일부 토큰은 이미 받았을 수 있다.
- 처리 도중 멈춘 RECEIVED는 매일 03시 정리 배치가 FAILED로 바꾸고, 관리자가 재실행하거나 확인 처리로 닫는다.
- 예전처럼 DLX로 직접 보낸 FCM 실패 메시지(x-death 없음)는 더 이상 생기지 않는다. 배포 전에 DLQ에 쌓인 것만
  `recordFailedMessage`가 `TICKET_NOTIFICATION` FAILED로 기록한다.

### 메일 — 한 번만 시도 (`MEMBER_REJECTED_MAIL`, `TICKET_MAIL`)

메일 2종은 outbox/inbox로 "한 번은 시도한다"까지만 보장하고, 실패해도 다시 보내지 않는다(`RabbitMqManager.ONE_SHOT_TYPES`).
메일이 알리려는 내용(가입 심사 결과, 예매 안내)은 사용자가 앱·웹에서 다시 찾아볼 수 있지만, 다시 보내면 이미 받은 사람에게
같은 메일이 중복으로 간다. `MailService` 호출이 실패하면 예외를 던지되, 그 예외를 삼켜 메시지는 확인 처리되고(그 자리
재시도·DLQ 없음) inbox만 FAILED로 남는다 — FAILED 기록마저 실패하면 RECEIVED로 남아 03시 정리 배치가 FAILED로 바꾼다.
관리자 재실행 대상이 아니다(아래 표) — FAILED는 확인 처리로 닫는다.

옛 `FailedEventService.retry()`는 재호출해도 부작용이 중복되지 않는다고 확인된 3종
(R2_OBJECT_UPLOAD/MEMBER_UPDATE/MEMBER_DELETE)만 자동 재실행을 허용했다.
`InboxEventService`도 같은 기준(재호출 시 부작용이 중복되는가)으로 판단하되, outbox로 새로
옮겨진 타입까지 재평가해 아래 표의 ✅ 타입으로 넓혔다:

| 허용 | 타입 | 이유 |
|---|---|---|
| ✅ | MEMBER_UPDATE/MEMBER_DELETE | Redis/공연정리/OAuth unlink/이니시스 파트너 탈퇴 표시 모두 멱등하거나 이미 처리된 상태를 흡수 |
| ✅ | R2_OBJECT_UPLOAD(legacy) | `is_updated=true`로 세팅하는 멱등한 bulk update(이미지 재검증은 하지 않음) — 더 이상 발행되지 않는 타입이라 전환 전 적재분에만 해당 |
| ✅ | MAINTENANCE_REDIS_EVICT | 캐시 키 삭제라 멱등 |
| ✅ | INQUIRY_CREATED_SLACK | 중복 발송돼도 내부 관리자 채널에 한 번 더 알림이 갈 뿐이라 저위험 |
| ✅ | PAYMENT_WEBHOOK_REORDER_SLACK | 같은 이유로 저위험(관리자 채널 알림 중복뿐, 주문 상태는 바꾸지 않음) |
| ✅ | PLATFORM_PARTNER_REGISTER/PLATFORM_PARTNER_UPDATE | 이니시스 AML 정보등록이 upsert라 같은 요청을 다시 보내도 결과가 같음 |
| ✅ | URGENT_NOTICE_CACHE_EVICT / PERFORMANCE_AUTOCOMPLETE_SYNC | 캐시 키 삭제 또는 커밋된 DB 상태로 다시 맞추는 동작이라 멱등 |
| ✅ | PERFORMANCE_DETAIL_CACHE_EVICT | `Cache.invalidate(key)`라 멱등 — 이미 비어 있는 엔트리를 다시 지우는 것뿐 |
| ✅ | USER_LOG/USER_LOG_BATCH | `bulkInsert`는 upsert가 아니지만 DONE 표시와 한 트랜잭션이라, FAILED·멈춘 RECEIVED면 삽입도 롤백된 상태 — 다시 실행해도 중복 적재 없음 |
| ✅ | TICKET_NOTIFICATION / PERFORMANCE_NOTICE_NOTIFICATION | 이벤트 하나가 수신자 한 명이고, 기기가 알림 기록의 읽음 여부로 이미 받은 알림을 거르므로 다시 보내도 사용자에게는 한 번만 보임(위 "알림 — 읽음까지 재시도"). 알림 기록은 처음 처리권을 잡을 때 이미 만들어짐 |
| ❌ | MEMBER_REJECTED_MAIL | 메일은 한 번만 시도(위 "메일 — 한 번만 시도"). 재실행하면 사용자에게 안내 메일이 중복 발송됨 |
| ❌ | TICKET_MAIL | 메일은 한 번만 시도. 재실행하면 예매 성공·취소 안내 메일이 중복 발송됨 |
| ❌ | PLATFORM_PARTNER_CONTACT_SYNC | 파트너 연락처 재동기화 — 중복 호출의 실제 영향(멱등 여부)이 확인되지 않아 보수적으로 제외 |

**멈춘 RECEIVED 정리 배치 (`stalledInboxEventJob`, 매일 03시 — `StalledInboxEventScheduler`):** 소비자가 처리 중에 죽거나
FAILED 기록마저 실패하면, 같은 메시지의 재전달은 처리권 때문에 건너뛰어져 MQ에서 사라지고 행만 RECEIVED로 남는다. 타입과
관계없이 처리권이 만료된 RECEIVED를 FAILED(사유: 처리 도중 멈춤)로 바꿔 관리자 목록에 올린다. 다시 실행하지는 않는다 —
✅ 타입은 관리자가 재실행하고, ❌ 타입(메일 등)은 확인 처리로 닫는다.

```
stalledInboxEventJob
   ├─ beforeJob: cutoff = DB 현재 시각 (처리권이 DB now()로 정해지므로 같은 시계 기준, 재시작이면 최초 값 유지)
   ├─ Partitioner: 대상(RECEIVED, lease_until NULL 또는 < cutoff) id MIN/MAX → 4등분
   └─ Worker(파티션마다 병렬)
        ├─ reader: 구간 안 대상 id를 id 순으로 100건씩 (keyset이라 앞 행이 FAILED로 빠져도 밀리지 않음)
        └─ writer: 그 id 중 지금도 RECEIVED이고 처리권이 만료된 행만 FAILED로 UPDATE
                   (읽은 뒤 소비자가 다시 처리권을 잡았거나 끝낸 행은 건드리지 않음)
```

허용되지 않은 타입이거나 `FAILED` 상태가 아닌 건에 재실행을 요청하면
`UnsupportedInboxEventRetryException`(400)으로 거부된다 — 그 경우 `acknowledge`(확인만)로
유도한다.

### outbox 큐 — quorum + 전달 한도, DLQ 식별 헤더(biz-id/event-type)

`outbox.*` 큐(옛 단일 큐 `outboxEventQueue` 제외)는 quorum 큐로 선언되어 브로커가 전달 횟수를 직접
세고, 한도(`MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT`)를 넘으면 앱 상태와 무관하게 DLX로 보낸다.
발행 메시지에는 `biz-id`/`event-type` 헤더도 함께 실어, DLQ 소비가 본문을 역직렬화하지 않고도
이벤트를 식별할 수 있게 한다.

```
outbox.* 큐 (quorum, x-delivery-limit=2, 교환기 DLX / 라우팅 키 DLQ)
   │  소비자가 처리 도중 비정상 종료 → 메시지가 큐로 되돌아옴 → 전달 횟수 한도 초과
   ▼
RabbitMqManager.recordFailedMessage(message)
   ├─ 헤더(biz-id, event-type) 있고 유효함       → 본문 역직렬화 없이 이벤트 id/타입 확정
   └─ 헤더 없음(헤더 적용 전 발행분) 또는 형식 오류 → OutboxCdcMessage 본문 파싱으로 대체
        │
        ▼
recordDeadLetteredOutboxEvent(eventId, eventType, reason)   ← 이후 처리는 기존과 동일
```

**관련 컴포넌트**
- `RabbitMqManager.createOutboxQueue` — quorum 큐 선언. 같은 이름의 classic 큐가 이미 있어 선언이
  거부돼도 예외를 던지지 않고 기존 큐를 그대로 소비(큐 종류를 바꾸려면 비우고 삭제 후 재기동 필요)
- `RabbitMqManager.createLegacyOutboxQueue` — 옛 단일 큐는 quorum으로 바꾸지 않고 classic 유지
- `OutboxPollingScheduler` — 발행 시 `biz-id`/`event-type` 헤더 설정
- `MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT/BIZ_ID_HEADER/EVENT_TYPE_HEADER` — 전달 한도·헤더 키 상수

### `x-death` 헤더가 없는 DLQ 메시지 — `FcmNotificationSender`의 직접 발행

`FcmNotificationSender.sendToDeadLetterQueue`는 FCM 전송에서 영구적으로 실패한 토큰(만료/무효)을 브로커의
dead-letter 메커니즘을 거치지 않고 DLX/DLQ로 **직접** 발행한다 — 대응하는 `outbox_event`/
`inbox_event` row가 없다. `RabbitMqManager.recordFailedMessage`는 `x-death` 헤더가 있으면(=
`outboxEventQueue`에서 재시도가 소진된 정상 경로) 아무것도 하지 않고 로그만 남긴다
(`dispatchOutboxEventType`/`retryOutboxEvent`가 실패 시점에 이미 `markFailed`를 남겨뒀으므로).
`x-death` 헤더가 없으면(=이 직접 발행 케이스) 새 `event_id`(`UUID.randomUUID()`)를 발급해
`inbox_event`에 `FAILED` row 하나를 즉시 기록한다(`InboxEventRepository.recordDirectFailure`) —
원본이 outbox를 거치지 않았으므로 재전달로 재시도되지 않는다.

### `failed_event` 테이블 자체는 남아 있다

과거 기록 보존을 위해 `failed_event` 테이블을 DROP하지 않았다 — 코드에서만 더 이상 쓰지 않는다
(`FailedEvent`/`FailedEventService`/`FailedEventRepository`/`FailedEventType`/
`DeadLetterDescribable` 등 관련 Java 클래스는 전부 삭제했다). 과거 실패 이력을 조회해야 하면
DB 콘솔에서 직접 `SELECT * FROM failed_event`로 확인한다. 테이블을 완전히 제거하고 싶으면
별도 liquibase changeset으로 명시적 DROP을 추가해야 한다(TODO.md 참고).

## 운영 설정 — DB 쪽 1회성 수동 작업 (코드로 자동화 불가)

REPLICATION 권한 부여와 publication 생성은 일반 마이그레이션 계정(Liquibase가 쓰는 role) 권한
밖이라 앱 코드/배치로 자동화할 수 없다. **DB 프로바이더를 바꿀 때마다(현재 Supabase → 추후 다른
클라우드 Postgres) 새 인스턴스에서 다시 실행해야 한다.**

```sql
-- REPLICATION 권한이 있는 전용 role (least privilege — outbox_event 하나만 SELECT)
CREATE ROLE outbox_cdc_replication WITH REPLICATION LOGIN PASSWORD '...';
GRANT SELECT ON outbox_event TO outbox_cdc_replication;

-- pgoutput이 구독할 publication (OutboxCdcEngine의 publication.autocreate.mode=filtered가
-- 존재하지 않으면 자동 생성하지만, 권한 문제로 실패할 수 있어 미리 만들어두는 쪽을 권장)
CREATE PUBLICATION outbox_cdc_publication FOR TABLE outbox_event;
```

이 role의 접속 정보를 `CDC_DATABASE_HOST/PORT/NAME/USERNAME/PASSWORD` 환경변수로 주입한다 —
`DATABASE_URL`(커넥션 풀러)이 아니라 `LIQUIBASE_DATABASE_URL`과 같은 계열의 **direct
connection**이어야 한다(로지컬 복제 프로토콜은 pgbouncer 같은 트랜잭션 풀러를 통과하지 못한다).

## 테스트 범위

- `InboxEventRepository`의 원자적 upsert(`tryBeginProcessing`)와 `InboxEventAdvanceRepository`의
  커서 조회는 실제 Postgres로 검증해야 하는 대상이다(`@DataJpaTest` + `Replace.NONE`) — Mockito로는
  `ON CONFLICT ... WHERE` 조건부 동작 자체를 검증할 수 없다.
- `RabbitMqManager.processOutboxBatch`/`processByType`/`retryOutboxEvent`의 이벤트 타입별 분기,
  배치 처리, 실패 시 markFailed는 `RabbitMqManagerTest`에 Mockito 기반으로 포함돼 있다.
- DLQ 헤더(biz-id/event-type) 우선 해석과 outbox quorum 큐 선언 배선은 `RabbitMqManagerDeliveryLimitTest`
  (Mockito)가, 실제 브로커가 quorum 선언을 받아들이고 같은 이름의 classic 큐와 충돌해도 기동이
  이어지는지는 `RabbitMqManagerDeadLetterIntegrationTest`가 실제 RabbitMQ로 검증한다.
- `InboxEventService.retry`/`acknowledge`의 판단 로직(FAILED 가드, 재실행 허용 타입 가드)은
  `InboxEventServiceRetryTest`(Mockito, `RabbitMqManager`는 mock)가, `getDetail`의 실제 DB
  조회/payload 파싱은 `InboxEventServiceTest`(`@DataJpaTest`)가 나눠서 검증한다 — 각 타입이
  재실행 시 실제로 어떤 협력 서비스를 호출하는지는 `RabbitMqManagerTest`가 이미 커버하므로
  중복 검증하지 않는다.
- `BusinessAuthService.processRegistration`/`processUpdate`/`markFailed`(PortOne 호출 자체)는
  `BusinessAuthServiceTest`에 Mockito 기반으로 포함돼 있다 — self-invoke(`markFailed`)는
  `self` 필드를 mock으로 교체해 "호출됐는지"만 검증한다(REQUIRES_NEW 트랜잭션 자체의 동작은
  Mockito로 검증할 수 없음).
- **`OutboxCdcEngine`(Debezium 엔진 자체)은 자동화 테스트 대상에서 제외한다** — 로컬 test
  DB는 `wal_level=logical`이 없고(별도 인프라 준비 필요), `@Profile("!test")`로 아예 비활성화돼
  있다. WAL 캡처 → RabbitMQ 발행 전체 경로는 위 "운영 설정" 섹션의 수동 검증 절차로 확인한다:
  회원정보 수정 API 호출 → RabbitMQ 관리 UI에서 `outboxEventQueue` 메시지 확인 → `inbox_event`
  row가 `DONE`으로 남는지 → 실제 부수효과(캐시 갱신/메일 발송 등) 발생 확인.
