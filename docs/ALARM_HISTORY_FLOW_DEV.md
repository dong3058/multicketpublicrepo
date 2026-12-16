# 알림 이력 (Alarm History)

회원이 받은 FCM 푸시(주문 알림, 공연 공지 알림)의 제목·본문·출처·읽음 여부를 기록하고 조회하는
기능이다. 제목·본문은 발행 시점에 완성된 문자열로 `alarm_history`에 그대로 저장된다(조회 시점에
주문·공지를 다시 조인해 만들지 않는다). 행의 id는 자체 채번하지 않고 알림 inbox 이벤트
(`inbox_event.id`)의 id를 그대로 쓴다 — 알림 outbox 한 행이 수신자 한 명에 대응하고, 소비측이
처리권을 처음 잡는 같은 SQL 문장에서 이 행도 함께 만든다(재시도로 같은 inbox를 다시 잡아도 같은
id라 두 번 생기지 않는다). 그래서 적재는 발행(outbox) → 소비(inbox 처리권 획득) 두 단계로 나뉜다.

## 1. 주문 알림 — outbox 발행 (`PaymentTransactionService.*AndNotify`)

결제 확정/실패/취소 웹훅 처리의 일부다 — 전체 호출 경로와 조건은
`TICKET_PURCHASE_FLOW_DEV.md` §4-2 참고. 여기서는 알림 outbox 발행만 본다.

```
PaymentTransactionService.{confirmFailAndNotify | batchFailIfPendingAndNotify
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
        ▼  [@Transactional]
confirmSuccess(...) 로 SUCCESS 확정
        │
        ▼
TicketAlarm.of(order, ACCEPT) → outboxEventPublisher.publish(TICKET_NOTIFICATION, toEvent(order))
  (재고를 바꾸지 않는 경로라 releaseOrder CTE를 타지 않고 같은 트랜잭션에서 바로 발행)
```

제목은 `{공연명} {구매 완료|환불|결제 실패}`, 본문은 결제·환불 금액(`{N,NNN}원이 결제/환불되었습니다`,
결제 실패인데 환불액도 0이면 "결제된 금액이 없습니다")이다. 이 시점엔 아직 `alarm_history` 행이
생기지 않는다 — outbox에는 "누구에게 무엇을 보낼지"만 적재되고, 실제 기록·발송은 아래 §3에서 한다.

**관련 컴포넌트**
- `TicketAlarm.of` — 주문·알림 종류로 수신자를 거르고(수신 거부/탈퇴 제외), `toEvent`로 제목·본문을 완성한 `AlarmNotificationEvent`를 만듦
- `Member.acceptsOrderNotification` — `orderNotificationEnabled`가 비어 있으면(null) 끈 것으로 봄
- `OrderStockPort.releaseOrder` / `OrderStockJdbcAdapter` — 재고 복원과 함께 `outbox_event` 행을 같은 CTE 문장으로 적재

## 2. 공연 공지 알림 — outbox 발행 (`PerformanceNoticeService.create`)

창작자가 공연 공지를 최초 등록할 때만 실행된다(수정은 다시 보내지 않음). 수신자가 수백~수천 명일
수 있어 회원 id를 앱으로 읽어 오지 않고 INSERT ... SELECT 한 문장으로 수신자 한 명당 outbox 한 행씩 쓴다.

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
         ├─ 있음 → 그 회차 결제완료(SUCCESS) 주문 회원 중 order_notification_enabled=TRUE 전원
         └─ null → 공연 전체 결제완료 주문 회원 중 동일 조건
       각 회원마다 outbox_event 행 하나(payload = AlarmNotificationEvent(memberId, subject, body,
       PERFORMANCE_NOTICE, noticeId)) — event_id는 gen_random_uuid()
```

제목은 `[{공연명}] 새 공지`, 본문은 공지 제목이다.

**관련 컴포넌트**
- `AlarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox` — 수신자를 앱으로 읽지 않고 INSERT ... SELECT 한 문장으로 outbox에 다건 적재
- `PerformanceNoticeService.create` — 공지 저장·outbox 발행을 한 트랜잭션으로 묶는 진입점

## 3. 알림 발송 — outbox 소비 (`RabbitMqManager`)

`TICKET_NOTIFICATION`/`PERFORMANCE_NOTICE_NOTIFICATION` outbox는 큐 하나(`outbox.NOTIFICATION`)로 모여
1건씩 소비된다(전체 outbox 파이프라인은 `OUTBOX_CDC_FLOW_DEV.md` 참고). 처리권을 처음 잡는 순간
`alarm_history` 행을 함께 만든다 — 발송보다 기록이 먼저 있어야 기기가 받은 알림의 읽음 여부를 물을 수
있기 때문이다.

```
메시지 수신 (outbox.NOTIFICATION — TICKET_NOTIFICATION/PERFORMANCE_NOTICE_NOTIFICATION 공용)
        │
        ▼
RabbitMqManager.beginAlarmProcessing(message)
        │
        ▼  [한 문장 — WITH inbox AS (...), alarm AS (...)]
InboxEventRepository.tryBeginAlarmProcessing(eventId, ..., alarm)
  ├─ 처리권을 못 잡음(이미 처리 중·DONE) → alarm_history도 0행 → 스킵
  └─ 처리권을 잡음 → alarm_history(id=inbox.id, memberId, subject, body, sourceType, sourceId, is_read=FALSE) INSERT
        │
        ▼
FcmNotificationSender.sendAlarm(event, alarmId)
  └─ 회원의 Redis 세션(살아 있는 기기) 전부에 data-only 푸시 — data: {alarmId, sourceType, sourceId, title, body}
        │
        ▼
성공(기기 1대 이상 수신) → InboxEventRepository.markDone
실패(일시 오류·sendEach 호출 실패) → markFailed → 예외 전파 → 재시도(배치 재시도 → DLX까지)
```

알림은 더 이상 "한 번만 시도"가 아니다 — 기기가 푸시를 띄우기 전에 `GET /alarm/{alarmId}/read`로
읽음 여부를 확인해 이미 읽은 알림은 띄우지 않으므로, inbox가 DONE이 될 때까지 같은 알림이 여러 번
재전달돼도 사용자에게는 한 번만 보인다(`OUTBOX_CDC_FLOW_DEV.md`의 "알림 — 읽음까지 재시도" 참고).
`alarm_history` 행은 처리권을 처음 잡는 순간 이미 만들어져 있으므로 재시도에서 다시 만들지 않는다
(`ON CONFLICT (id) DO NOTHING`).

**관련 컴포넌트**
- `InboxEventRepository.tryBeginAlarmProcessing` — 처리권 upsert와 `alarm_history` INSERT를 한 문장으로 묶음(수신자 단위로 바뀌기 전의 옛 payload는 `AlarmNotificationEvent.isComplete()`가 false라 기록을 만들지 않고 처리권만 잡음)
- `FcmNotificationSender.sendAlarm` — 알림 기록 id를 푸시 data의 `alarmId`로 실어 보냄

## 4. 내 알림 이력 조회 (`GET /alarm/history`)

```
GET /alarm/history?cursorId={직전 응답 마지막 항목의 alarmId, 첫 페이지는 생략}
        │
        ▼
AlarmHistoryService.getMyList(cursorId)   [@Transactional(readOnly = true)]
        │
        ▼
AlarmHistoryAdvanceRepository.getList(memberId, cursorId)
  WHERE member_id = ? [AND id < cursorId]  ORDER BY id DESC  LIMIT 21
  → alarm_history 컬럼을 그대로 AlarmHistoryItemDto로 projection(조인 없음 — subject/body가 이미 저장돼 있음)
        │
        ▼
AlarmHistoryCursorResponse { items(최대 20, alarmId/subject/body/sourceType/sourceId/read/createdAt), hasNext }
```

**관련 컴포넌트**
- `AlarmHistoryAdvanceRepository` — `(member_id, id)` 인덱스로 정렬 없이 범위 스캔하는 커서 페이징

## 5. 알림 읽음 조회/처리 (`GET`, `PATCH /alarm/{alarmId}/read`)

푸시를 받은 기기가 알림을 띄우기 전에 읽음 여부를 묻고, 이미 읽었으면 띄우지 않는다. 띄웠으면 읽음
처리를 호출한다 — 서버가 재시도로 같은 알림을 여러 번 보내도 사용자에게는 한 번만 보이게 하는 장치다.
남의 알림 id는 존재 여부를 드러내지 않도록 없는 알림과 같은 404로 답한다.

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

**관련 컴포넌트**
- `AlarmHistoryService.getReadStatus`/`markRead` — 본인 알림만 조회·갱신, 남의 알림은 404로 가림
- `AlarmHistoryRepository.markRead` — 이미 읽은 알림도 1행이라 여러 기기가 동시에 불러도 결과가 같음

## 데이터 모델 — `alarm_history`

| 컬럼 | 설명 |
|---|---|
| `id` | 자체 채번 안 함 — 알림 inbox 이벤트(`inbox_event.id`)를 그대로 씀 |
| `member_id` | 수신 회원 id. 탈퇴 시 member 행이 하드 삭제되므로 FK 없이 값만 둠 |
| `subject`, `body` | 발행 시점에 완성된 제목·본문(조회 시점에 다시 만들지 않음) |
| `source_type` | `ORDER`(주문 알림)/`PERFORMANCE_NOTICE`(공연 공지 알림) |
| `source_id` | 종류에 따라 `orders.order_id` 또는 `performance_notice.id`를 가리킴(FK 없음) |
| `is_read` | 읽음 여부 — 기기가 푸시를 띄우기 전 확인, 띄운 뒤 true로 갱신 |
| `create_date`, `update_date` | 처리권을 처음 잡은 시각(BaseTime) |

인덱스 `(member_id, id)`로 회원별 최신순 커서 페이징을 정렬 없이 범위 스캔한다(`id`는 inbox 행 id라
소비측이 처음 받은 순서로 커진다).

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `alarm/AlarmHistory.java` | 이력 엔티티(조회·읽음 처리 전용, JPA로 직접 저장하지 않음) |
| `alarm/AlarmSourceType.java` | 이력 출처 종류(`ORDER`/`PERFORMANCE_NOTICE`) |
| `alarm/TicketAlarm.java`, `TicketAlarmKind.java` | 주문 알림 수신자·문구 재료(§1) |
| `alarm/event/AlarmNotificationEvent.java` | 알림 outbox payload(수신자·제목·본문·출처) |
| `alarm/port/AlarmHistoryPort.java`, `alarm/adapter/AlarmHistoryPersistenceAdapter.java` | out port와 구현 |
| `alarm/repository/AlarmOutboxJdbcRepository.java` | 공연 공지 수신자별 outbox 다건 적재(INSERT ... SELECT, §2) |
| `alarm/repository/AlarmHistoryRepository.java` | JPA — 단건 조회·읽음 처리(`markRead`) |
| `alarm/repository/AlarmHistoryAdvanceRepository.java` | 커서 페이징 조회(§4) |
| `alarm/dto/AlarmHistoryItemDto.java`, `AlarmReadStatusResponse.java` | 조회·읽음 처리 응답 DTO |
| `alarm/service/AlarmHistoryService.java`, `alarm/controller/AlarmHistoryController.java` | `GET /alarm/history`, `GET`/`PATCH /alarm/{alarmId}/read` 진입점 |
| `outbox/repository/InboxEventRepository.java` (`tryBeginAlarmProcessing`) | 처리권 upsert와 `alarm_history` INSERT를 한 문장으로 묶음(§3) |
| `fcm/service/FcmNotificationSender.java` (`sendAlarm`) | 알림 기록 id를 담아 FCM 발송 |
| `payment/service/PaymentTransactionService.java` | `*AndNotify` 경로에서 `TicketAlarm`으로 outbox 발행(§1) |
| `payment/port/OrderStockPort.java`, `payment/adapter/OrderStockJdbcAdapter.java` | `releaseOrder` CTE에 outbox 행 적재 |
| `performancenotice/service/PerformanceNoticeService.java` | 공지 등록 시 알림 outbox 다건 발행(§2) |
| `member/domain/entity/Member.java` | `acceptsOrderNotification()` — 주문 알림 수신 여부 판단 |
| `db/changelog/changes/117-add-alarm-history.sql` | `alarm_history` 테이블·인덱스 생성 |
