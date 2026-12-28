# 티켓 구매·결제 흐름

> 파일 위치: `docs/TICKET_PURCHASE_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.ticket.*`, `com.yeogong.demo.payment.*`
> 상태 전이 자체(허용 규칙·가드)는 `docs/ORDER_STATUS_FSM.md`. 알림 발행 메커니즘은 `docs/ALARM_HISTORY_FLOW_DEV.md` §1.
> 설계 이유(락 키 통합, HALF_OPEN 통과, PortOne을 최종 기준으로 삼는 이유 등)는 문서가 아니라
> `PaymentService`/`PaymentWebhookService`/`PaymentTransactionService`/`PortOneAvailabilityGuard`/
> `PendingOrderCancellationService`의 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 유료 흐름 | `PENDING` →(결제 확인/웹훅)→ `SUCCESS`/`FAIL` |
| 무료·100% 할인 흐름 | 예매 시점에 `confirmSuccess()` 즉시 호출 — `PENDING` 거치지 않음, FSM 범위 밖 |
| 재고 동시성 | 애플리케이션 락 없음 — `WHERE amount_left >= qty` 원자적 UPDATE(회차 단위)가 최종 방어선. 회원 단위는 `MemberPurchaseLock`(메모리), 주문 상태 전이는 `OrderStatusLock`(메모리, orderId 키) |
| paymentId ↔ orderId | 서로 역산 불가 — `orderRepository.findPaymentKeyByOrderId` / `findOrderIdByPaymentKey`로 매 방향 변환 |
| PortOne 장애 대응 | resilience4j 서킷브레이커 `portOne` 하나를 실시간 경로·배치가 공유(§7) |
| PENDING 만료 정리 | 메인 경로(Redis delayed queue, 10분) + 안전망 배치(1시간 주기, §6) |
| 환불 비율 | `RefundPolicy` enum — 관람일까지 남은 일수 기준(§9) |

---

## 1. 티켓 예매 (`POST /ticket/purchase`)

| API | 요청 DTO | 할인 지정 단위 |
|---|---|---|
| v1 `POST /api/v1/ticket/purchase` | `TicketPurchaseRequest` | 주문 전체 1개(`discountId`) — 모든 줄에 동일 적용 |
| v3 `POST /api/v3/ticket/purchase`(`TicketV3Controller`) | `TicketPurchaseRequestV3` | 줄(티켓 종류×매수)마다 1개(`ticketItems[].discountId`) |

양쪽 다 `TicketPurchaseForm.toPurchaseLines()`로 `TicketPurchaseLine`(ticketType·count·discountId) 목록을 만들어 아래 흐름 하나를 공유한다.

```
TicketPurchaseService.purchase(request)
        │
        ▼
portOneAvailabilityGuard.assertAvailable()        ──OPEN──▶ TicketException(§7)
        ▼
validatePurchaseItems(items)                      ──비어있음/수량≤0──▶ TicketException
        ▼
ticketDatePort.findWithPerformanceById(ticketDateId)   (JOIN FETCH, soft-delete 제외)
        │                                          ──없음──▶ TicketException
        ▼
validateTicketDateWindow   (지난 공연 / 시즌 예매 오픈 전)   ──▶ TicketException
        ▼
performance = ticketDate.getPerformance()
validatePurchasablePerformance  (KOPIS 연동 / 공연-회차 불일치)  ──▶ TicketException
        ▼
validateTicketOpen        (performance.ticketOpenDate)        ──▶ TicketException
        ▼
validateAgeLimit          (ageLimit≥19만 검사, 회원유형 공통)
  ├─ authCheck!=true 또는 생년월일 없음 → IdentityVerificationRequiredException (428)
  └─ 출생연도 > 올해−ageLimit         → PurchaseEligibilityException(AGE_RESTRICTED, 400)
        ▼
validateReservationDeadline (limitTime)                        ──▶ TicketException
        ▼
validateMaxPerPerson        (요청 1건 합계, DB 조회 없음)        ──▶ TicketException
        ▼
validateTicketTypes → unitPrices 확정 (시즌의 deleted=false 행 우선)  ──▶ TicketException
        ▼
memberService.securityMemberRead()
        ▼
MemberPurchaseLock.executeWithLock(memberId, ...)   대기 7초
  ├─ 대기 초과   → TicketException
  └─ 인터럽트    → TicketException
        │ [락 보유]
        ▼
TicketOrderTransactionService.createOrderAndDeduct(...)   [트랜잭션 없음]
  ┌─────────────────────────────────────────────────────────────────────┐
  │ validateCumulativeLimit — 회차 누적(PENDING+SUCCESS) + 요청 > 한도 → TicketException │
  │ loadApplicableDiscounts(items) — discountId distinct 조회·검증(§1-a)  │
  │   ├─ 존재하지 않는 discountId 포함 → TicketException("할인 정보를 찾을 수 없습니다.") │
  │   └─ 다른 공연/다른 시즌의 할인   → TicketException                     │
  │ [할인] TicketDiscountPolicy.discountAmounts(lines) 줄마다 할인액 계산(§1-a) │
  │ totalPrice = Σ(unitPrice × count) − Σ 줄별 할인액                       │
  │ totalPrice>0 && (이름/휴대폰 미입력) → TicketException                   │
  │ Order 메모리 생성(PENDING, buyerInfo·discount 스냅샷 기록)                │
  │ [totalPrice==0] confirmSuccess()+updatePaidAt (FSM 밖 — 초기 상태 결정)   │
  │          ▼                                                             │
  │ orderStockPort.insertOrderDeductingStock(...)  ← CTE 한 문장, 자동 커밋   │
  │   WITH stock(UPDATE amount_left WHERE amount_left>=qty)                │
  │        , new_order(INSERT orders FROM stock)                          │
  │        , snapshot(INSERT order_member_snapshot)                       │
  │        , purchase_log(INSERT ticket_pur_chase_log, unnest 배열 — 줄마다  │
  │                        applied_discount_type/value/name/discount_amount 포함) │
  │   0행(재고부족) → 아무것도 안 씀 → TicketException("잔여 티켓이 부족")      │
  └─────────────────────────────────────────────────────────────────────┘
        │ [커밋 후 락 해제]
        ▼
[totalPrice≠0] ticketOrderCacheService.setPurchaseToken(paymentKey)  Redis TTL 10분
               pendingOrderQueueProducer.offer(orderId)  지연 10분 적재(§6-a)
[totalPrice==0] 토큰 발급·큐 적재 생략 — 이미 SUCCESS
        ▼
TicketPurchaseResponse(status, paymentKey, productName, totalPrice, member.name/phone/email)
```

| 검증 순서 | 항목 | 회원 락 |
|---|---|---|
| 0 | 서킷브레이커 OPEN(§7) | 획득 전 |
| 1 | items 비어있음/수량≤0 | 획득 전 |
| 2 | 지난 날짜·공연/회차 불일치·연령 제한·예매 마감 | 획득 전 |
| 3 | 인당 최대 예매수(요청 1건)·존재하지 않는 티켓 타입 | 획득 전 |
| 4 | 회원 락 대기 초과/인터럽트 | — |
| 5 | 회차 누적 매수 초과 | 보유 중 |
| 6 | 재고 부족(원자적 차감, 0행) | 보유 중 |

| orderId ↔ paymentId 변환 필요 시점 | 메서드 |
|---|---|
| orderId만 알고 PortOne 호출해야 함(confirm/cancel/배치) | `findPaymentKeyByOrderId` |
| 웹훅으로 paymentId만 들어옴 | `findOrderIdByPaymentKey` — 못 찾으면 로그만 남기고 건너뜀 |

### 1-a. 할인 적용 — 구매 항목(줄) 단위 (`TicketDiscountPolicy`)

할인은 티켓 종류 불문(과거 `DiscountTicketTypePolicy` 할인-티켓타입 연결표 폐지), 티켓 한 장당 할인 1개 제약만 줄(`TicketPurchaseLine`) 단위로 유지.

| DiscountType | 줄 하나(단가 `unitPrice`, 수량 `count`)의 할인액 |
|---|---|
| PERCENT | 같은 할인을 쓰는 줄들의 소계 합에 한 번만 내림 적용, 줄별 몫은 누적 결제액의 차로 환산(소계×(100−value)/100) |
| FIXED | `min(value, unitPrice) × count` |

| 검증 (`loadApplicableDiscounts`) | 실패 시 |
|---|---|
| 요청에 있는 discountId가 전부 존재 | `TicketException("할인 정보를 찾을 수 없습니다.")` |
| `Discount.assertApplicableTo(performanceId)` | 다른 공연의 할인 → `TicketException` |
| `Discount.assertApplicableToSeason(ticketDate.getSeason())` | 다른 시즌의 할인 → `TicketException` |

| 줄에 쓰인 할인 개수 | `Order`의 주문 단위 스냅샷(`applyDiscountSnapshots`) |
|---|---|
| 0개 | 스냅샷 없음 |
| 1개(v1 기본, v3도 전 줄이 같은 할인이면) | type/value만 기록 |
| 2개 이상(v3만) | type/value 하나로 못 나타내 비움 |

`orders.applied_discount_name` 컬럼은 폐지(§migration 128) — 주문 단위 할인명은 저장하지 않고, 조회 시점에 `TicketPurChaseLog`(id 오름차순, 즉 요청 순서)를 `AppliedDiscountNames.join`으로 조립한다. 종류·값·이름이 모두 같은 행은 한 번만 넣고, 이름이 하나도 없으면 null.

줄마다 실제 적용된 할인(type/value/name)과 그 줄의 `discountAmount`는 `TicketPurChaseLog.recordDiscount`로 행마다 따로 남는다(§migration 127) — 주문 스냅샷이 없어도 티켓별 할인은 행에서 그대로 복원된다.

**관련 컴포넌트**
- `PortOneAvailabilityGuard` — 서킷브레이커 상태 공용 가드(§7)
- `MemberPurchaseLock` — 회원 id 키 메모리 락(Caffeine+ReentrantLock, 참조 카운트로 키 삭제)
- `TicketOrderTransactionService.createOrderAndDeduct` — 할인 적용·Order 생성은 메모리, 쓰기는 `OrderStockPort` 한 문장
- `TicketDiscountPolicy` — 줄 단위 할인 금액 계산(§1-a), 할인-티켓타입 연결표는 갖지 않음
- `AppliedDiscountNames` — 주문 단위 할인명을 구매 로그에서 조회 시점에 조립(§1-a), 주문 목록·메일이 공유. 할인별 매수까지 붙이는 `joinWithCount`는 창작자 CSV·예매자 리스트 전용
- `TicketPurchaseForm`/`TicketPurchaseLine` — v1·v3 요청을 공통 줄 목록으로 변환하는 인터페이스/레코드
- `OrderStockPort`/`OrderStockJdbcAdapter` — JPA 미경유 JDBC CTE, `StockWriteBehaviorIntegrationTest`가 컬럼 단위 검증
- `ticketOrderCacheService` — Redis 구매 토큰 발급(원자적 GET+DEL로 confirm에서 소비)
- `PaymentIdGenerator` — `"order-" + UUID`로 `paymentKey` 생성(클라이언트는 이 값을 `PortOne.requestPayment`에 그대로 전달)

---

## 2. 결제 확인 (`POST /ticket/confirm`)

> 무료 주문(§1, totalPrice==0)은 이미 SUCCESS — 클라이언트는 `status==PENDING`일 때만 호출한다.

```
PaymentService.confirm(request)
        │
        ▼
portOneAvailabilityGuard.assertAvailable()          ──OPEN──▶ TicketException
orderPort.findOrderIdByPaymentKey(paymentId)         ──없음──▶ TicketException
        ▼
orderStatusLock.executeWithLock(orderId, ...)   대기 30초(§8)
  ┌───────────────────────────────────────────────────────────────┐
  │ assertOwnership(orderId, memberId)              ──불일치──▶ TicketException │
  │ ticketOrderCacheService.checkAndDeletePurchaseToken(paymentId)  Redis Lua GET+DEL │
  │                                                  ──false──▶ TicketException(세션 만료) │
  │ getOrderStatus(orderId) != PENDING               ──▶ TicketException │
  │ existsByOrderIdAndMemberWithdrawn(DELETED)       ──true──▶ TicketException │
  │          ▼                                                      │
  │ paymentClientService.confirmPayment(paymentId, token, amount)  ← PortOne API │
  │          ▼ [try]                                                │
  │ confirmSuccessAndMail(orderId, memberId, paidAt, amount, method)│
  │   findByOrderIdAndTicketOrderStatus(PENDING)     ──없음──▶ AlreadyProcessedOrderException │
  │   validateMember / validatePrice(amount, paidAmount) ──불일치──▶ TicketException │
  │   claimStatus(PENDING→SUCCESS) 조건부 UPDATE     ──0행──▶ AlreadyProcessedOrderException │
  │   order.confirmSuccess()+updatePaidAt+updatePaymentMethod        │
  │   + TICKET_MAIL(TICKET_PAYMENT_SUCCESS) outbox (이메일 동의 회원만) │
  │          │                                                      │
  │   ┌─ [성공] → PaymentConfirmResponse(paymentKey, SUCCESS, orderId, paidAmount, discountAmount) │
  │   └─ [catch TicketException 금액불일치]                          │
  │          ▼                                                      │
  │        cancelPaymentByAdmin(orderId, amount)  ← PortOne 전액취소(skipWebhook=true) │
  │          └─ PgProviderFailureException → TicketException        │
  │          ▼                                                      │
  │        confirmFailAndNotify(orderId)  ← 관리자 취소는 웹훅 안 옴, 여기서 직접 FAIL 확정 │
  │          └─ AlreadyProcessedOrderException → 조용히 넘어감(경쟁)  │
  │          ▼                                                      │
  │        PaymentConfirmResponse(paymentId, FAIL, orderId, 0, 0)   │
  └───────────────────────────────────────────────────────────────┘
```

**관련 컴포넌트**
- `OrderStatusLock` — orderId 키 메모리 락, confirm/cancel/관리자환불/웹훅/배치가 공유(§8)
- `ticketOrderCacheService.checkAndDeletePurchaseToken` — Redis Lua GET+DEL, 중복 confirm 차단
- `PaymentTransactionService.confirmSuccess`/`confirmFailAndNotify` — 금액·회원 검증, 알림 outbox는 `ALARM_HISTORY_FLOW_DEV.md` §1
- `PaymentClientService` — PortOne API 래퍼, `@CircuitBreaker`로 §7에 실패 집계

**TICKET_MAIL 페이로드(`TicketMailEvent`) — 성공/취소 공통**

| 필드 | 값 |
|---|---|
| `reservationNumber` | `order.paymentKey` |
| `occurredAt` | 성공=`paidAt`, 취소=`cancelledAt` |
| `ticketCount`/`originalAmount` | `TicketPurChaseLog.originalCount`/`unitPrice` 합 — release가 `count`를 0으로 지우기 전인 트랜잭션 안에서 계산 |
| `discountName` | `ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc` 결과를 `AppliedDiscountNames.join`으로 조립(§1-a) |
| `discountAmount`/`paidAmount` | 주문 스냅샷(`resolveDiscountAmount`/`getOriginalPaidAmount`) |
| 메일 제목 | `[멀티켓] {performanceTitle} 예매가 확정/취소되었습니다`(`TicketMailTemplateSupport.subjectTitle`) |
| 이메일 알림 미동의 | 페이로드 자체를 적재하지 않음(`ticketMailPayload`) |

---

## 2-1. 취소 예상 금액 조회 (`GET /order/ticket/{paymentId}/cancel-amount`)

```
PaymentService.previewCancelAmount(paymentId)
        ▼
orderPort.findOrderIdByPaymentKey(paymentId)
        ▼
paymentTransactionService.calculateExpectedCancelAmount(orderId, memberId)
  └─ assertCancellable — 회원 일치·SUCCESS 상태·구매로그 존재·미수령·공연 시작 전  ──▶ TicketException
        ▼
ticketOrderCacheService.setCancelPreview(paymentId, preview)   Redis TTL 10분
```

| 응답 필드 | 값 |
|---|---|
| `expectedRefundAmount` | `order.calculateRefundAmount(now)`(§9) |
| `currentCancelableAmount` | 취소 전 결제 잔액 |
| `cancelFeeAmount` | `currentCancelableAmount − expectedRefundAmount` |
| `validForMinutes` / `cancelValidUntil` | 10분 / `now + 10분` — 이 조회 결과로 실제 취소를 처리할 수 있는 마감 |
| `cancelableUntil` | `order.enableDate` — 이후 취소 불가 |
| `refundMethod` / `expectedRefundPeriod` | `order.paymentMethod` / `RefundPeriodGuideResolver.describe` |

**관련 컴포넌트**
- `TicketOrderCacheService.setCancelPreview` — §3 `cancelPayment`가 그대로 소비(재계산 없음)

---

## 3. 결제 취소 (`POST /ticket/cancel`)

```
PaymentService.cancelPayment(request)   [메서드 자체엔 트랜잭션 없음]
        ▼
portOneAvailabilityGuard.assertAvailable() / memberService.securityMemberRead()  (DB 없이 선검증)
orderPort.findOrderIdByPaymentKey(paymentId)       ──없음──▶ TicketException
        ▼
orderStatusLock.executeWithLock(orderId, ...)
  ┌───────────────────────────────────────────────────────────────┐
  │ assertUserCancellable(orderId, memberId)  — SUCCESS 상태 + assertCancellable 재사용 │
  │ ticketOrderCacheService.getAndDeleteCancelPreview(paymentId)                      │
  │   ├─ 없음(미조회/만료)        → TicketException                                    │
  │   └─ preview.memberId≠요청회원 → TicketException                                   │
  │          │                                                                        │
  │     ┌─[expectedRefundAmount==0] PortOne 미호출 ───────────────────────────┐         │
  │     │  confirmCancel(orderId, now, 0)  ↓ 아래 공통 쓰기                    │         │
  │     │  return PaymentCancelResponse(CANCEL, refund=0)                     │         │
  │     └────────────────────────────────────────────────────────────────────┘         │
  │          ▼ [expectedRefundAmount≠0]                                                │
  │     paymentClientService.getPayment(paymentId)  ← PortOne 재조회(최종확인, §10)      │
  │       ├─ PaymentRecordNotFoundException → TicketException                          │
  │       └─ 이미 isCancelled() → TicketException("이미 취소된 주문")                     │
  │          ▼                                                                         │
  │     paymentClientService.cancelPayment(...)                                        │
  │       ├─ PaymentRecordNotFoundException → TicketException                          │
  │       └─ PgProviderFailureException → TicketException                             │
  │          ▼                                                                         │
  │     confirmCancel(orderId, now, expectedRefundAmount)                              │
  └───────────────────────────────────────────────────────────────┘

confirmCancel(orderId, cancelledAt, refundAmount)  [트랜잭션 없음]
  [짧은 readOnly] order 조회, assertTransition(status, CANCEL) ──거부──▶ TicketException
    TICKET_MAIL(TICKET_CANCEL) outbox 준비(이메일 동의 회원만)
  order.cancelOrder(cancelledAt, refundAmount)
  orderStockPort.releaseOrder(...)  ← CTE 한 문장: 선점(claimed=읽은상태)+구매로그0+재고복원+outbox
    └─ 선점 0행(다른 경로가 먼저) → TicketException
```

**관련 컴포넌트**
- `PaymentTransactionService.confirmCancel` — FSM 검증은 짧은 readOnly, 쓰기는 `OrderStockPort.releaseOrder` 한 문장
- `Order.calculateRefundAmount(asOf)` — 관람일 기준 환불 비율 계산(§9)
- 실패해도 뒤이은 `Transaction.Cancelled` 웹훅이 보정(§4)
- TICKET_MAIL 페이로드 필드는 §2 표와 동일(`occurredAt`=`cancelledAt`) — 취소수수료는 저장하지 않고 메일 쪽에서 `paidAmount − refundAmount`로 계산(`TicketCancelMailSend`)

### 3-2. 관리자 대행 취소/환불

```
POST /admin/order/{orderId}/cancel  (PENDING 전용)
  AdminOrderService.cancelPendingOrder(orderId)
    → getOrderStatus != PENDING → TicketException
    → PendingOrderCancellationService.tryExpirePendingOrder(orderId)  (§6과 동일 로직)

PATCH /admin/order/{orderId}/refund  (SUCCESS → CANCEL)
  AdminOrderService.refundOrder → PaymentService.adminCancelPayment(orderId, request)
    orderStatusLock.executeWithLock(orderId, ...)
      findByIdWithMember            ──없음──▶ TicketException
      status != SUCCESS             ──▶ TicketException
      validateForCancel(orderId, memberId, amount)  — amount != calculateRefundAmount(now) → TicketException
        ├─[amount==0] confirmCancel(orderId, now, 0)
        └─[amount≠0]  getPayment 재조회(이미 취소? → TicketException)
                       → cancelPaymentAsAdmin(CancelRequester.Admin, 관리자 사유)
                       → confirmCancel(orderId, now, amount)
```

**관련 컴포넌트**
- `PaymentTransactionService.validateForCancel` — 취소 시점에 정책 금액을 재계산해 요청 금액과 비교(캐시 미사용, §2-1과 다른 경로)
- 목록/상세 조회의 "할인금"은 `Order.estimateDiscountAmount()`가 `appliedDiscountType`/`Value`로 원가를 역산한 추정치(원가 컬럼 자체가 없음, PERCENT는 `결제확정금액×100/(100−할인율)`를 원 미만 올림(`Math.ceilDiv`)으로 역산 — 구매 시 내림한 결제액(§1-a)이 그대로 나오게 하려면 역산은 반대로 올림이어야 함)

---

## 4. PortOne 웹훅 처리 (`POST /ticket/webhook`)

| 웹훅 타입 | 의미 |
|---|---|
| `Transaction.Paid` | 결제 완료 |
| `Transaction.Failed` | 결제 시도 자체가 실패(카드 거절·이탈 등 — 돈이 오간 적 없음) |
| `Transaction.Cancelled` / `Transaction.PartialCancelled` | 결제 성공 후 취소(전체·부분 동일 취급, 매수 단위 부분 환불 없음) |

| DB 상태 \ 수신 웹훅 | Paid | Failed | Cancelled/Partial |
|---|---|---|---|
| PENDING | PortOne 재조회 후 SUCCESS 확정(금액불일치·탈퇴회원은 §6에 위임+Slack) | Slack 안내만 적재(§6에 위임) | `confirmFailAndNotify`로 FAIL 확정(드문 안전망, 관리자 취소는 보통 `skipWebhook=true`라 이 분기를 타지 않음) |
| SUCCESS | — (상태 자체가 안 옴) | — | PortOne 재조회 후 `webhookConfirmCancelAndNotify` |
| FAIL | §4-1-a 역전 검증 | 건너뜀 | §4-1-b 불일치 검증 |
| CANCEL | §4-1-a 역전 검증 | 건너뜀 | 건너뜀(멱등) |

```
WebhookController.handleWebhook(rawBody)
        ▼
Svix 서명 검증                                ──실패──▶ 400 (PaymentWebhookVerificationException)
        ▼
portOneAvailabilityGuard.assertAvailable()    ──OPEN──▶ TicketException → catch(Exception) → 500(재시도 유도)
        ▼
rawBody → WebHookDto 파싱
paymentId → orderId (findOrderIdByPaymentKey)  ──못찾음──▶ 로그만, 종료
        ▼
switch(type)
  ├─ Transaction.Paid                              → withWebhookLock(handleTransactionPaid)
  ├─ Transaction.Failed                             → withWebhookLock(handleTransactionFailed)
  ├─ Transaction.Cancelled/PartialCancelled         → withWebhookLock(handleTransactionCancelled)
  └─ 그 외                                           → 건너뜀(debug)

withWebhookLock = OrderStatusLock(orderId) 대기 30초(§2·§3·§6과 같은 키)
```

### 4-1. Transaction.Paid

```
handleTransactionPaid(orderId, pgTimestamp)
        ▼
getOrderStatus(orderId)
  ├─ SUCCESS      → 건너뜀(멱등)
  ├─ FAIL/CANCEL  → verifyPaidAfterFinalized(§4-2)
  └─ PENDING
        ▼
     paymentClient.getPayment(orderId)         ──PaymentRecordNotFoundException──▶ 건너뜀(PENDING 유지, §6이 정리)
        ▼  payment.status != PAID → 건너뜀(에러 로그)
     existsByOrderIdAndMemberWithdrawn(DELETED) ──true──▶ 건너뜀(§6에 위임)
        ▼
     confirmSuccessAndNotify(orderId, paidAt, paidAmount, paymentMethod)
       ├─[AlreadyProcessedOrderException] confirm()과 경쟁 → 건너뜀
       └─[TicketException, 금액불일치] → PENDING 유지(§6에 위임)
            outboxEventPublisher.publish(PAYMENT_WEBHOOK_REORDER_SLACK, ...)
```

### 4-2. 상태 확정 후 뒤늦은 반대 웹훅 — 순서 역전 검증

PortOne은 순서 도착을 보장하지 않는다 — FAIL/CANCEL 확정 뒤 `Paid`, FAIL 확정 뒤 `Cancelled`가 뒤늦게 올 수 있다.
상태는 자동으로 되돌리지 않는다(이미 재고 복원·환불 등 부수효과가 끝난 뒤라 자동 롤백이 더 위험).

```
verifyPaidAfterFinalized(orderId, finalizedStatus, pgTimestamp)      verifyCancelledAfterFailed(orderId, pgTimestamp)
        ▼                                                                    ▼
paymentClient.getPayment(orderId) 재조회                             paymentClient.getPayment(orderId) 재조회
  ├─ PaymentRecordNotFoundException → INFO(정상), 종료                  ├─ PaymentRecordNotFoundException → INFO(정상), 종료
  ▼ status==PAID?                                                      ▼ isCancelled()?
  Yes → ⚠️ ERROR 로그 + PAYMENT_WEBHOOK_REORDER_SLACK outbox 발행        Yes → ⚠️ ERROR 로그 + PAYMENT_WEBHOOK_REORDER_SLACK outbox 발행
        (수동 확인 필요 — 정산/환불)                                            (수동 확인 필요 — 정산/환불)
  No  → INFO(정상 일치), 종료                                            No  → INFO(정상 일치), 종료
```

### 4-3. Transaction.Failed

```
handleTransactionFailed(orderId, pgTimestamp)
        ▼
getOrderStatus != PENDING → 건너뜀(이미 처리, 알림 없음)
        ▼ PENDING
outboxEventPublisher.publish(PAYMENT_WEBHOOK_REORDER_SLACK, ...)   ← FAIL 확정은 §6이 담당
```

### 4-4. Transaction.Cancelled (+ PartialCancelled)

```
handleTransactionCancelled(orderId, pgTimestamp)
        ▼
getOrderStatus(orderId)
  ├─ PENDING → confirmFailAndNotify(orderId)   (드문 안전망)
  ├─ SUCCESS
  │     ▼ paymentClient.getPayment(orderId) 재조회   ──PaymentRecordNotFoundException──▶ 건너뜀
  │     ▼ isCancelled()? (CancelledPayment/PartialCancelledPayment — 형제 타입, 둘 다 확인 필요)
  │     No  → 건너뜀(에러 로그)
  │     Yes → cancelledAt/cancelledAmount 추출
  │           webhookConfirmCancelAndNotify(orderId, cancelledAt, cancelledAmount)
  │             assertTransition(status, CANCEL) 거부 → TicketException
  │             expectedRefundAmount = calculateRefundAmount(cancelledAt)
  │               불일치 시 처리는 막지 않고 ⚠️ 에러 로그만(PortOne 실제 금액을 그대로 신뢰, §9)
  │             order.cancelOrder(cancelledAt, cancelledAmount)
  │             releaseOrder — 선점(SUCCESS만)+구매로그0+재고복원+outbox, 선점 0행 → TicketException
  ├─ CANCEL  → 건너뜀(멱등)
  └─ FAIL    → verifyCancelledAfterFailed(§4-2)
```

**관련 컴포넌트**
- `WebhookController` — Svix 서명 검증, `catch(Exception)→500`으로 재시도 유도
- `PaymentWebhookReorderSlackEvent`/`RabbitMqManager.buildPaymentWebhookReorderSlackMsg` — 관리자 Slack 안내(`OUTBOX_CDC_FLOW_DEV.md` 참고)
- FCM 티켓 알림(ACCEPT/PAYMENT_FAIL/MEMBER_CANCEL) 발행 조건·payload는 `ALARM_HISTORY_FLOW_DEV.md` §1 — 이 문서의 `confirmFailAndNotify`/`webhookConfirmCancelAndNotify`/`confirmSuccessAndNotify`가 그 발행 지점이다

---

## 5. PENDING 주문 자동 만료 처리

| 경로 | 트리거 | 역할 |
|---|---|---|
| 메인(§5-a) | Redis(Redisson) delayed queue, 생성 10분 후 | 거의 실시간 처리 |
| 안전망(§5-b) | Spring Batch, 매 정각 — cutoff 1시간 | 메인 경로가 놓친 것만 뒤늦게 처리. **`@Scheduled` 현재 주석 처리(master 병합 전용 조치, 병합 전까지 자동 실행 안 됨)** |

두 경로는 `PendingOrderCancellationService.tryExpirePendingOrder`를 공유 호출한다(로직 단일화).

### 5-a. 메인 경로

```
TicketPurchaseService.purchase() 커밋 후
        ▼
PendingOrderQueueProducer.offer(orderId, 10, MINUTES)   Redisson delayed queue
        │ (10분 경과 — destination blocking queue로 이동)
        ▼
PendingOrderQueueConsumer  (워커 스레드 2개, blockingQueue.take() 무한 대기)
  circuitBreakerRegistry("portOne").getState() != CLOSED
    └─▶ offer(orderId, 1, MINUTES) 재적재 후 다음 아이템
        ▼ CLOSED
  PendingOrderCancellationService.tryExpirePendingOrder(orderId)
```

워커 예외는 전부 흡수(로그+Sentry) — 워커가 죽으면 메인 경로 전체가 멈추므로 절대 죽지 않게 한다. 흡수된 실패는 안전망이 뒤늦게 재처리.

### 5-b. 안전망 배치

```
PendingOrderScheduler.runPendingOrderFailJob()   (@Scheduled, 현재 주석 처리)
        ▼
circuitBreakerRegistry("portOne") != CLOSED → Job launch 자체 생략
        ▼ CLOSED
pendingOrderJobListener.beforeJob() — cutoff = now − 60분 (재시작 시 최초 값 유지)
        ▼
PendingOrderPartitioner — getMinMax(cutoff)로 orderId 범위 조회, 4파티션 균등분할(대상 없으면 빈 파티션)
        ▼ [4 Worker 병렬]
JdbcPagingItemReader (pageSize=100, keyset) — WHERE status=PENDING AND id BETWEEN ... AND create_date<cutoff
        ▼ 100건씩
PendingOrderItemProcessor → PendingOrderCancellationService.tryExpirePendingOrder(orderId)
```

예외는 `pendingOrderWorkerStep`의 `skipLimit(10)`(파티션당)로 흡수, 다음 실행에서 재시도.

### 공통 로직 — `tryExpirePendingOrder`

```
orderStatusLock.tryExecuteWithLock(orderId, ...)   비대기(tryLock)
  └─ 선점 실패 → 다른 경로가 처리 중, 조용히 skip
        ▼ [획득]
getOrderStatus(orderId) != PENDING → skip (confirm/웹훅이 먼저 처리한 경우)
        ▼ PENDING
cancelPaymentByAdmin(orderId)  ← paymentClientService.cancelPaymentByAdmin(paymentId, null), skipWebhook=true
        ▼
batchFailIfPending(orderId)  ← findByOrderIdAndTicketOrderStatus(PENDING), 있으면 failPaymentWithFullRefund()
                                 + releaseOrder(선점+구매로그0+재고복원+PAYMENT_FAIL outbox)
```

| `cancelPaymentByAdmin` 결과 | PortOne 상태 의미 | 후속 |
|---|---|---|
| 성공 | 결제 기록 있어 취소됨 | `batchFailIfPending`으로 직접 FAIL 확정 |
| `PaymentAlreadyCancelledException` | 이미 취소됨(경쟁) | 〃 |
| `PaymentRecordNotFoundException` | 결제 시도 기록 자체 없음(PortOne 결제창 미오픈) | 〃 |
| `PaymentNotPaidException` | 아직 `READY`(미승인, confirm 미호출) | 〃 |
| `PaymentClientException`/`PgProviderFailureException` | 그 외 오류·PG사 오류 | 예외 전파 → 배치 skipLimit/컨슈머 catch — 이 건은 보류, 다음 주기 재시도 |

| 호출부 | PortOne 결제 기록 없음(`PaymentRecordNotFoundException`/`PaymentNotPaidException`) 시 처리 |
|---|---|
| §5 `PendingOrderCancellationService`(메인·안전망 공유) | 정상 흐름으로 흡수 — 취소 호출 생략, 직접 FAIL 확정까지 계속 진행 |
| §4 웹훅 `handleTransactionPaid`/`handleTransactionCancelled` | 처리할 정보 없음 — 로그만, 스킵(PENDING 유지 → §5가 정리 / SUCCESS인데 없으면 조사 대상) |
| §2 `confirm()` | 즉시 `TicketException`으로 클라이언트 응답, DB는 PENDING 유지(→ §5가 정리) |
| §3 `cancelPayment`/`adminCancelPayment` | `TicketException` 그대로 전파(관리자 확인 필요할 수 있어 조용히 넘기지 않음) |

**관련 컴포넌트**
- `PendingOrderCancellationService` — 메인·안전망 공유 로직 본체
- `PendingOrderQueueProducer`/`Consumer` — Redis 기반 메인 경로(Redis 서버 보관이라 앱 재시작으로 유실 안 됨)
- `PendingOrderScheduler`/`Partitioner`/`ItemProcessor` — 안전망 배치

---

## 6. 결제 상태 동시성 — 락 통합과 서킷브레이커

### 6-1. 주문 단위 락 통합(`OrderStatusLock`, 키=orderId)

```
confirm/cancel(paymentId→orderId) ──┐
관리자 환불(orderId) ────────────────┤
웹훅(paymentId→orderId) ─────────────┼─▶ OrderStatusLock(orderId)  ← 같은 주문은 한 번에 하나
PENDING 만료(컨슈머·배치, orderId) ───┘      (만료 처리만 tryLock 비대기)
        ▼
PaymentTransactionService 전이 메서드
  UPDATE orders SET status=:to WHERE order_id=:id AND status=:from   (최종 방어선)
    ├─ 1행 → 도메인 메서드로 나머지 필드 반영·재고 복원·알림
    └─ 0행 → 다른 경로가 먼저 바꿈 → 아무것도 안 함
```

예전 Redisson 락은 confirm/cancel이 paymentId, 나머지가 orderId로 키가 갈려 서로 막지 못했다 — 지금은 모두 orderId.
락은 JVM 메모리 전제(인스턴스 2대면 안 막음) — 그 경우의 최종 방어선이 위 조건부 UPDATE다.

### 6-2. PortOne 재조회 — 락은 우리끼리만, 돈은 PortOne이 최종 기준

| 위치 | 재조회 시점 | 확인 대상 |
|---|---|---|
| §3 `cancelPayment` | 취소 API 호출 직전 | 이미 `CancelledPayment`인지(중복 차단) |
| §4-1 `handleTransactionPaid`(PENDING) | `confirmSuccess` 전 | 실결제 여부·금액·시각 |
| §4-2 `verifyPaidAfterFinalized`/`verifyCancelledAfterFailed` | 뒤늦은 반대 웹훅 수신 시 | 웹훅 순서 역전/상태 불일치 여부 |
| §4-4 `handleTransactionCancelled`(SUCCESS) | `webhookConfirmCancel` 전 | 실제 취소 시각·금액 |
| §5 `PendingOrderCancellationService` | `cancelPaymentByAdmin` 호출 | 결제 시도 기록 존재 여부 |

### 6-3. 서킷브레이커(resilience4j, `portOne`)

| 설정 | 값 |
|---|---|
| `failureRateThreshold` | 50% |
| `slidingWindowType` / `slidingWindowSize` | TIME_BASED / 20초 |
| `waitDurationInOpenState` | 30초 |
| `permittedNumberOfCallsInHalfOpenState` | 10 |
| `automaticTransitionFromOpenToHalfOpenEnabled` | true |
| 실패로 집계하는 예외 | `PgProviderFailureException`만 (PG사 자체 오류) |

| PortOne 호출 결과 | 변환 | 서킷브레이커 집계 |
|---|---|---|
| `PaymentNotFoundException` | `PaymentRecordNotFoundException` | 안 함 |
| `PgProviderException` | `PgProviderFailureException` | **함** |
| 그 외(타임아웃 등) | `PaymentClientException` | 안 함 |

| 게이트 | 허용 상태 | 위치 |
|---|---|---|
| 실시간 경로(`PortOneAvailabilityGuard`) | CLOSED·HALF_OPEN | 예매/confirm/cancel 메서드 맨 첫 줄, 웹훅은 서명 검증 직후 |
| 메인 경로(큐 컨슈머) | CLOSED만 | 아이템 단위 — 아니면 1분 지연 재적재 |
| 안전망 배치 | CLOSED만 | Job 진입 지점 — 아니면 launch 자체를 생략(개별 실패는 skipLimit) |

실시간 경로가 HALF_OPEN도 통과시키는 이유: CLOSED만 허용하면 resilience4j가 HALF_OPEN 판단에 쓸 시험 호출 자체가 발생하지 않아 영영 OPEN에 머문다(배경은 `PortOneAvailabilityGuard` 클래스 주석). 체크 직후 OPEN으로 바뀌는 레이스는 `CallNotPermittedException`을 `GlobalExceptionHandler`가 503으로 변환(웹훅 경로는 `WebhookController`가 로컬 500으로 먼저 처리).

---

## 7. 재고 보호 전략

| 계층 | 방법 |
|---|---|
| 구매 유입량 | `RateLimitPolicy.TICKET_PURCHASE` 전역 버킷 |
| 구매, 회원 단위 | `MemberPurchaseLock`(단일 인스턴스 전제) |
| 구매, DB | `WHERE amount_left >= qty` 원자적 차감 — 최후 방어선 |
| 결제 확인, Redis | 구매 토큰 GET+DEL(TTL 10분) — 중복 confirm 차단(유료만 발급) |

| 동시 요청 시나리오 | 결과 |
|---|---|
| 잔여 1석, 다른 회원 2명 동시 요청 | A `amount_left 1≥1` 성공 / B `0≥1` 실패(재고부족) |
| 인당 최대 2매, 같은 회원 1매씩 동시 3건 | 1·2번 락 순차 획득 후 성공(누적 2) / 3번째 `2+1>2` 거부 |

---

## 8. 환불 금액 정책 (`Order.calculateRefundAmount`)

| 취소 주체 | 계산 |
|---|---|
| 고객 직접 취소(SUCCESS→CANCEL) | 관람일까지 남은 일수 기준 차등 환불(아래 표) |
| 관리자/시스템 확정(→FAIL, 결제 완결 자체가 없던 경우) | 예외 없이 전액 환불 |

| 관람일까지 남은 일수 | 환불 비율 |
|---|---|
| 10일 이상 | 100% |
| 9~7일 | 90% |
| 6~3일 | 80% |
| 2~1일 | 70% |
| 당일 | 취소 불가(`assertCancellableAt`) |

결제액×비율/100이 나누어떨어지지 않으면 원 미만 올림(`Math.ceilDiv`) — 비율 100% 이하라 올려도 결제액을 넘지 않는다.

**예외**: 예매 후 24시간 이내 + 관람일 3일 전까지 취소는 비율과 무관하게 전액 환불(`RefundPolicy.GRACE_PERIOD_*`). 날짜 비교는 시각이 아니라 `ChronoUnit.DAYS.between(날짜, 날짜)`(자정 기준) — 크리에이터 통계 D-Day 집계와 동일 관례.

이 표는 `RefundPolicy` enum 하나에 있고, 실제 계산(`Order.calculateRefundAmount`)·`GET /notice/refund-policy`·취소 규정 공지 문구(`NoticeService.getCancelRefundNotice`) 세 곳이 공유한다.

```java
// Order.java — PortOne이 실제로 확정한 금액을 신뢰하는 쪽이 운영 경로
public void cancelOrder(LocalDateTime cancelledAt, long actualRefundAmount) {
    applyCancellation(cancelledAt, actualRefundAmount);
}
```

| 메서드 | 상태 |
|---|---|
| `cancelOrder(LocalDateTime, long)` | §3·§4-4가 사용 — 운영 경로 |
| `failPaymentWithFullRefund()` | §2·§4-1·§4-4·§5의 `batchFailIfPending`이 사용 — 운영 경로, FAIL로 귀결되는 경로는 이 메서드 하나뿐 |

무인자 `cancelOrder()`/`failPayment()`는 프로덕션 호출부가 없는 죽은 코드였다 — 삭제 완료(테스트는 `cancelOrder(LocalDateTime, long)`/`failPaymentWithFullRefund()`로 갱신).

관리자/시스템 FAIL 경로(`failPaymentWithFullRefund`로 귀결) 4곳:

| 경로 | 상황 |
|---|---|
| §2 confirm 금액 불일치 → `confirmFailAndNotify` | 관리자 자동 취소 직후 직접 확정 |
| §4-1 웹훅 Paid 금액 불일치·탈퇴 회원 | §5에 위임(Slack 안내만 적재) |
| §4-4 웹훅 Cancelled의 PENDING 분기 → `confirmFailAndNotify` | 드문 안전망 |
| §5 `batchFailIfPending` | PENDING 만료 정리(메인 10분/안전망 1시간) |

`ticket_order_status='FAIL'` 주문은 통계·정산이 SUCCESS/CANCEL만 집계하므로 매출에 영향 없음 — 다만 주문 상세의 "전액 환불됨" 표시를 위해 DB 값 자체를 정리해 둔다.

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `ticket/service/TicketPurchaseService.java` | `POST /ticket/purchase` — 예매 검증·락·재고 차감 오케스트레이션(§1), v1·v3 공통 |
| `ticket/controller/TicketV3Controller.java`(app) | `POST /api/v3/ticket/purchase` — 항목별 할인 전용 컨트롤러(§1) |
| `ticket/service/TicketOrderTransactionService.java` | 누적 매수 검사·할인 조회/적용·Order 생성(§1) |
| `ticket/policy/TicketDiscountPolicy.java` | 줄 단위 할인 금액 계산(§1-a) |
| `ticket/dto/TicketPurchaseForm.java`, `TicketPurchaseLine.java` | v1·v3 요청을 공통 줄 목록으로 변환하는 인터페이스/레코드(§1) |
| `ticket/dto/TicketPurchaseRequestV3.java`, `TicketPurchaseItemV3.java` | v3 요청 DTO(§1) |
| `ticket/entity/TicketPurChaseLog.java` | 구매 로그 — 줄 단위 할인 스냅샷(type/value/name/discountAmount) 기록(§1-a) |
| `db/changelog/changes/127-ticket-purchase-log-discount-snapshot.sql` | `ticket_pur_chase_log`에 할인 스냅샷 컬럼 추가, 과거 1행 주문은 `orders` 스냅샷을 복사(§1-a) |
| `db/changelog/changes/128-drop-orders-applied-discount-name.sql` | `orders.applied_discount_name` 삭제 — 주문 단위 할인명은 조회 시점에 `ticket_pur_chase_log`에서 조립(§1-a) |
| `ticket/policy/AppliedDiscountNames.java` | 구매 로그 스트림에서 주문 단위 할인명을 조립(중복 제거, 이름 없으면 null)(§1-a). `joinWithCount`는 할인별 매수까지 붙여 창작자 CSV·예매자 리스트가 씀 — [`CREATOR_STATS_QUERY_FLOW.md`](CREATOR_STATS_QUERY_FLOW.md) §5·§6 |
| `ticket/service/MemberPurchaseLock.java` | 회원 단위 예매 순차 처리 메모리 락 |
| `payment/port/OrderStockPort.java`, `payment/adapter/OrderStockJdbcAdapter.java` | 재고를 바꾸는 주문 쓰기 전체(예매·실패·취소)를 CTE 한 문장으로 |
| `payment/service/PaymentService.java` | `confirm`/`cancelPayment`/`adminCancelPayment`/`previewCancelAmount`/`getCashReceiptUrl`(§2·§2-1·§3) |
| `payment/service/PaymentWebhookService.java` | PortOne 웹훅 처리(§4) |
| `payment/service/PaymentTransactionService.java` | `confirmSuccess`/`confirmFail`/`confirmCancel`/`webhookConfirmCancel`/`batchFailIfPending`과 `...AndNotify` wrapper |
| `payment/service/OrderStatusLock.java` | orderId 키 메모리 락(§6-1) |
| `payment/service/PortOneAvailabilityGuard.java` | 실시간 경로 서킷브레이커 게이트(§6-3) |
| `payment/service/PaymentClientService.java` | PortOne API 호출 4종 + 예외 변환(§6-3) |
| `config/payment/PaymentCircuitBreakerConfig.java` | resilience4j `portOne` 설정값(§6-3) |
| `payment/pending/PendingOrderCancellationService.java`, `PendingOrderQueueProducer.java`, `PendingOrderQueueConsumer.java` | PENDING 만료 메인 경로(§5-a) |
| `payment/batch/PendingOrderScheduler.java`, `PendingOrderBatchConfig.java`, `PendingOrderPartitioner.java`, `PendingOrderItemProcessor.java` | PENDING 만료 안전망 배치(§5-b) |
| `payment/controller/WebhookController.java` | Svix 서명 검증, 예외 500 변환(§4) |
| `payment/policy/RefundPolicy.java`, `RefundPolicyResponse.java` | 환불 비율 정책(§8) |
| `payment/entity/Order.java` | `cancelOrder`/`failPayment*`/`calculateRefundAmount`/`estimateDiscountAmount`(§8) |
| `payment/dto/PaymentConfirmResponse.java`, `PaymentCancelResponse.java`, `CancelAmountPreviewResponse.java` | 응답 DTO |
| `ticket/dto/TicketPurchaseRequest.java`, `TicketPurchaseResponse.java` | 예매 요청·응답 DTO |
| `admin/service/AdminOrderService.java` | 관리자 취소/환불 얇은 래퍼(§3-2) |
| `event/event/TicketMailEvent.java`(domain) | TICKET_MAIL outbox 페이로드 레코드(§2) |
| `mail/domain/TicketMailData.java`(domain) | 컨슈머가 역직렬화해 메일 템플릿에 넘기는 데이터(§2) |
| `mail/service/TicketPaymentSuccessMailSend.java`, `TicketCancelMailSend.java`, `TicketMailTemplateSupport.java`, `AbstractMailSend.java`(infra) | 메일 제목/본문 렌더링(§2) — `TicketMailTemplateSupport`가 공통 컨텍스트(로고·QR·예매 상세)를 채움 |
