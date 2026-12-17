# 알림 이력 (Alarm History)

> 파일 위치: `docs/ALARM_HISTORY_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.alarm.*`
> 설계 이유(id를 자체 채번하지 않는 이유, 재전달 시 중복 방지)는 `TicketAlarm`/`InboxEventRepository`의 클래스·메서드 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 테이블 | `alarm_history` |
| id | 자체 채번 안 함 — 알림 inbox 이벤트(`inbox_event.id`)를 그대로 씀 |
| 적재 2단계 | ① outbox 발행(§1·§2, "누구에게 무엇을") → ② inbox 처리권 획득 시 insert(§3, 실제 기록) |
| 알림 종류 (`AlarmSourceType`) | `ORDER`(주문) / `PERFORMANCE_NOTICE`(공연 공지) |

## 1. 주문 알림 — outbox 발행

진입점: `PaymentTransactionService.{confirmFailAndNotify｜webhookConfirmCancelAndNotify｜confirmSuccessAndNotify}`
(결제 웹훅 전체 경로는 `TICKET_PURCHASE_FLOW_DEV.md` §4-2)

```
PaymentTransactionService.{confirmFailAndNotify
                           | webhookConfirmCancelAndNotify}(orderId, ...)
        │
        ▼  [짧은 readOnly 트랜잭션 — 주문 읽기]
TicketAlarm.of(order, kind)
  ├─ order.getMember() 탈퇴(행 없음) → Optional.empty()
  ├─ member.acceptsOrderNotification() == false → Optional.empty()
  └─ 그 외 → TicketAlarm(recipientMemberId, performanceTitle, kind)
        │
        ▼  [쓰기 한 문장 — OrderStockPort.releaseOrder CTE]
TicketAlarm.toEvent(order) → AlarmNotificationEvent(recipientMemberId, subject, body, ORDER, orderId)
outbox_event INSERT (TICKET_NOTIFICATION, payload = 위 AlarmNotificationEvent)
  └─ 상태 선점 0행(다른 경로가 먼저 처리) → outbox도 쓰지 않음

PaymentTransactionService.confirmSuccessAndNotify(orderId, ...)
        │
        ▼  [@Transactional] confirmSuccess(...)로 SUCCESS 확정
        │
        ▼  (재고를 바꾸지 않는 경로라 releaseOrder CTE를 타지 않고 같은 트랜잭션에서 바로 발행)
TicketAlarm.of(order, ACCEPT) → outboxEventPublisher.publish(TICKET_NOTIFICATION, toEvent(order))
```

| kind | 제목 | 본문 |
|---|---|---|
| `ACCEPT` | `{공연명} 구매 완료` | `{paidAmount+cancelAmount}원이 결제되었습니다` |
| `MEMBER_CANCEL` | `{공연명} 환불` | `{cancelAmount}원이 환불되었습니다` |
| `PAYMENT_FAIL` | `{공연명} 결제 실패` | `cancelAmount>0`: `{cancelAmount}원이 환불되었습니다` / 아니면 `결제된 금액이 없습니다` |

**관련 컴포넌트**
- `TicketAlarm.of` — 수신자 필터링(수신 거부/탈퇴 제외) + `toEvent`로 `AlarmNotificationEvent` 생성
- `Member.acceptsOrderNotification` — `orderNotificationEnabled`가 null이면 끈 것으로 봄
- `OrderStockPort.releaseOrder` / `OrderStockJdbcAdapter` — 재고 복원 CTE에 `outbox_event` 행도 같이 적재

## 2. 공연 공지 알림 — outbox 발행

진입점: `PerformanceNoticeService.create`(최초 등록 시만, 수정은 재발행 안 함)

```
PerformanceNoticeService.create(performanceId, request)   [@Transactional, @IsWriter]
        │
        ▼
performanceNoticePort.save(notice)
        │
        ▼  [INSERT ... SELECT 한 문장, 같은 트랜잭션]
AlarmHistoryPort.publishPerformanceNoticeAlarms(noticeId, performanceId, ticketDateId, subject, body)
  └─ AlarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox
       ticketDateId != null
         ├─ 있음 → 그 회차 SUCCESS 주문 회원 중 order_notification_enabled=TRUE 전원
         └─ null → 공연 전체 SUCCESS 주문 회원 중 동일 조건
       회원마다 outbox_event 행 1개(payload = AlarmNotificationEvent(memberId, subject, body,
       PERFORMANCE_NOTICE, noticeId), event_id = gen_random_uuid())
```

| 제목 | 본문 |
|---|---|
| `[{공연명}] 새 공지` | 공지 제목 |

**관련 컴포넌트**
- `AlarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox` — 수신자를 앱으로 읽지 않고 INSERT ... SELECT 한 문장으로 다건 적재
- `PerformanceNoticeService.create` — 공지 저장·outbox 발행을 한 트랜잭션으로 묶는 진입점

## 3. 알림 발송 — outbox 소비

진입점: `RabbitMqManager`(큐 `outbox.NOTIFICATION`, `TICKET_NOTIFICATION`/`PERFORMANCE_NOTICE_NOTIFICATION` 공용. outbox 파이프라인 전체는 `OUTBOX_CDC_FLOW_DEV.md`)

```
메시지 수신 (outbox.NOTIFICATION)
        │
        ▼
RabbitMqManager.beginAlarmProcessing(message)
        │
        ▼  [한 문장 — WITH inbox AS (...), alarm AS (...)]
InboxEventRepository.tryBeginAlarmProcessing(eventId, ..., alarm)
  ├─ 처리권을 못 잡음(이미 처리 중·DONE) → alarm_history도 0행 → 스킵
  └─ 처리권을 잡음 → alarm_history(id=inbox.id, memberId, subject, body, sourceType, sourceId, is_read=FALSE)
       INSERT ... ON CONFLICT (id) DO NOTHING
        │
        ▼
FcmNotificationSender.sendAlarm(event, alarmId)
  └─ 회원의 Redis 세션(기기) 전부에 data-only 푸시 — {alarmId, sourceType, sourceId, title, body}
        │
        ▼
성공(기기 1대 이상 수신) → InboxEventRepository.markDone
실패 → markFailed → 예외 전파 → 재시도(배치 재시도 → DLX)
```

| 결정 | 내용 |
|---|---|
| 중복 기록 방지 | `alarm_history.id = inbox_event.id` + `ON CONFLICT (id) DO NOTHING` → 재시도로 같은 inbox를 다시 잡아도 기록은 1행 |
| 중복 노출 방지 | 기기가 푸시를 띄우기 전 `GET /alarm/{id}/read`로 읽음 확인(§5) → 재전달돼도 사용자에게는 1회만 노출 |

**관련 컴포넌트**
- `InboxEventRepository.tryBeginAlarmProcessing` — 처리권 upsert + `alarm_history` INSERT를 한 문장으로 묶음(옛 payload가 `AlarmNotificationEvent.isComplete()`=false면 기록 없이 처리권만 잡음)
- `FcmNotificationSender.sendAlarm` — 알림 기록 id를 푸시 data의 `alarmId`로 전달

## 4. 내 알림 이력 조회

진입점: `GET /alarm/history?cursorId={직전 응답 마지막 alarmId, 첫 페이지 생략}`

```
AlarmHistoryService.getMyList(cursorId)   [@Transactional(readOnly = true)]
        │
        ▼
AlarmHistoryAdvanceRepository.getList(memberId, cursorId)
  WHERE member_id = ? [AND id < cursorId]  ORDER BY id DESC  LIMIT 21
  → alarm_history 컬럼 그대로 AlarmHistoryItemDto projection (조인 없음)
        │
        ▼
AlarmHistoryCursorResponse { items(최대 20), hasNext }
```

**관련 컴포넌트**
- `AlarmHistoryAdvanceRepository` — `(member_id, id)` 인덱스로 정렬 없이 범위 스캔하는 커서 페이징

## 5. 알림 읽음 조회/처리

진입점: `GET`, `PATCH /alarm/{alarmId}/read`

```
GET /alarm/{alarmId}/read                         PATCH /alarm/{alarmId}/read
        │                                                   │
        ▼                                                   ▼
AlarmHistoryService.getReadStatus(alarmId)         AlarmHistoryService.markRead(alarmId)
        │                                                   │
        ▼                                                   ▼
alarmHistoryPort.findById(alarmId)                 alarmHistoryPort.markRead(alarmId, memberId)
  .filter(isOwnedBy(memberId))                        UPDATE alarm_history SET is_read=true
  없음/남의 것 → 404                                    WHERE id=? AND member_id=?
        │                                             0행(없음/남의 것) → 404
        ▼                                                   │
AlarmReadStatusResponse(alarmId, read)             AlarmReadStatusResponse(alarmId, true)
```

| 결정 | 내용 |
|---|---|
| 404 통일 | 없는 알림과 남의 알림을 같은 404로 응답(존재 비노출) |

**관련 컴포넌트**
- `AlarmHistoryService.getReadStatus`/`markRead` — 본인 알림만 조회·갱신
- `AlarmHistoryRepository.markRead` — 이미 읽은 행도 1행 UPDATE(여러 기기 동시 호출해도 결과 동일)

## 데이터 모델 — `alarm_history`

| 컬럼 | 설명 |
|---|---|
| `id` | 자체 채번 안 함 — `inbox_event.id` |
| `member_id` | 수신 회원 id. 탈퇴 시 member 행 하드 삭제, FK 없음 |
| `subject`, `body` | 발행 시점에 완성된 문자열(조회 시점 재생성 없음) |
| `source_type` | `ORDER` / `PERFORMANCE_NOTICE` |
| `source_id` | `orders.order_id` 또는 `performance_notice.id` (FK 없음) |
| `is_read` | §5에서 갱신 |
| `create_date`, `update_date` | 처리권을 처음 잡은 시각(BaseTime) |

인덱스 `(member_id, id)` — 회원별 최신순 커서 페이징을 정렬 없이 범위 스캔.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `alarm/AlarmHistory.java` | 이력 엔티티(조회·읽음 처리 전용) |
| `alarm/AlarmSourceType.java` | `ORDER`/`PERFORMANCE_NOTICE` |
| `alarm/TicketAlarm.java`, `TicketAlarmKind.java` | 주문 알림 수신자·문구(§1) |
| `alarm/event/AlarmNotificationEvent.java` | 알림 outbox payload |
| `alarm/port/AlarmHistoryPort.java`, `alarm/adapter/AlarmHistoryPersistenceAdapter.java` | out port·구현 |
| `alarm/repository/AlarmOutboxJdbcRepository.java` | 공연 공지 수신자별 outbox 다건 적재(§2) |
| `alarm/repository/AlarmHistoryRepository.java` | JPA — 단건 조회·읽음 처리 |
| `alarm/repository/AlarmHistoryAdvanceRepository.java` | 커서 페이징 조회(§4) |
| `alarm/dto/AlarmHistoryItemDto.java`, `AlarmReadStatusResponse.java` | 응답 DTO |
| `alarm/service/AlarmHistoryService.java`, `alarm/controller/AlarmHistoryController.java` | `GET /alarm/history`, `GET`/`PATCH /alarm/{alarmId}/read` |
| `outbox/repository/InboxEventRepository.java` (`tryBeginAlarmProcessing`) | 처리권 upsert + `alarm_history` INSERT(§3) |
| `fcm/service/FcmNotificationSender.java` (`sendAlarm`) | FCM 발송, `alarmId` 전달 |
| `payment/service/PaymentTransactionService.java` | `*AndNotify` 경로(§1) |
| `payment/port/OrderStockPort.java`, `payment/adapter/OrderStockJdbcAdapter.java` | `releaseOrder` CTE에 outbox 행 적재 |
| `performancenotice/service/PerformanceNoticeService.java` | 공지 등록 시 알림 outbox 발행(§2) |
| `member/domain/entity/Member.java` | `acceptsOrderNotification()` |
| `db/changelog/changes/117-add-alarm-history.sql` | `alarm_history` 테이블·인덱스 생성 |
