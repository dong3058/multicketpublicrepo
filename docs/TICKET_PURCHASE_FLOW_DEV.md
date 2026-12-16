# 티켓 구매·결제 흐름

> 파일 위치: `docs/TICKET_PURCHASE_FLOW_DEV.md`
> 설계 배경(왜 락 키를 통합했는지, 왜 HALF_OPEN을 통과시키는지, 왜 PortOne을 최종 기준으로 삼는지 등)은
> 문서가 아니라 `PaymentService`/`PaymentWebhookService`/`PaymentTransactionService`/
> `PortOneAvailabilityGuard`/`PendingOrderCancellationService`의 클래스·메서드 주석 참고.

---

## 1. 티켓 예매 (`POST /ticket/purchase`)

```
POST /ticket/purchase  [로그인 필요, @Valid — 예매자 4개 필드 필수(이메일 형식·전화번호 숫자 10~11자리)]
        │
        │
        ▼
PortOneAvailabilityGuard.assertAvailable()   ← 서킷브레이커 CLOSED/HALF_OPEN 아니면(=OPEN) 여기서 즉시 반환(§6-2-2)
  └─ OPEN → TicketException("결제 서비스가 일시적으로 원활하지 않습니다...")  즉시 반환
     (무료 공연 예매도 가격을 아직 모르는 시점이라 함께 막힌다)
        │
        ▼
items 비어있는지 / 수량 1 이상인지 검사
  └─ 비어있으면 → TicketException("구매 항목이 비어 있습니다")  즉시 반환
        │
        ▼
TicketDate + Performance(+출연진) 한 번에 조회 — ticketDateRepository.findWithPerformanceById(ticketDateId)
  (JOIN FETCH — Performance.crewInfos가 즉시 로딩이라 함께 페치 조인, 뒤따르는 출연진 SELECT 없음)
  └─ 없으면 → TicketException("해당 날짜의 공연 티켓이 존재하지 않습니다")
        │
        ▼
지난 날짜 검증
  └─ now >= enableDate → TicketException("이미 지난 공연 날짜")
        │
        ▼
performance = ticketDate.performance   ← 공연을 따로 조회하지 않음
  └─ performance.id != 요청 performanceId → TicketException("선택한 회차가 해당 공연의 회차가 아닙니다")
        │
        ▼
TicketPurchaseService.validatePurchasablePerformance(performance, ticketDate)
  └─ performance.kopisId != null → TicketException("KOPIS 연동 공연은 예매할 수 없습니다")
        │
        ▼
TicketPurchaseService.validateTicketOpen(performance)
  └─ ticketOpenDate != null && now < ticketOpenDate → TicketException("아직 예매 오픈 전입니다...")
        │
        ▼
TicketPurchaseService.validateAgeLimit(performance)   ← 모든 회원 유형 대상. ageLimit이 null 또는 19 미만이면 통과
  ├─ authCheck != true       → IdentityVerificationRequiredException (428, data=IDENTITY_VERIFICATION_REQUIRED)  ← 관객·창작자 공통
  ├─ 출생연도(year) 없음      → 위와 동일 (428)
  └─ 출생연도 > 올해 - ageLimit (연 나이) → PurchaseEligibilityException (400, data=AGE_RESTRICTED)  ← 관객·창작자 공통
        │
        ▼
예매 마감 시간 검증 (limitTime != null 인 경우)
  └─ now >= enableDate - limitTime → TicketException("예매 마감 시간이 지났습니다. {N}분 전까지만")
        │
        ▼
인당 최대 예매수 검증 — 요청 1건 기준 (maxReservationPerPerson != null 인 경우, DB 조회 없음)
  totalRequested = sum(item.count)
  └─ totalRequested > maxPerPerson → TicketException("인당 최대 예매 수량을 초과 (최대 N매, 요청 M매)")
        │
        ▼
티켓 타입 유효성 검증 + 타입별 단가 확정
  ticketInfoRepository.findByPerformanceId(id) → 등록된 타입 목록
  └─ 요청 타입이 목록에 없으면 → TicketException("해당 티켓 타입이 존재하지 않습니다")
  unitPrices = 타입별 단가 (같은 타입 행이 여럿이면 deleted=false 행 우선) → 트랜잭션에 그대로 넘김
        │
        ▼
memberService.securityMemberRead()   ← 인증된 회원 조회
        │
        ▼
MemberPurchaseLock.executeWithLock(memberId, ...)   ← 회원 단위 메모리 락(Caffeine, 단일 인스턴스 전제)
  tryLock(waitTime=7s)
  ├─ 대기 초과 → TicketException("이미 처리 중인 예매 요청이 있습니다")
  └─ 인터럽트 → TicketException("예매 처리가 중단되었습니다")
        │
        ▼  [회원 락 보유 중]
TicketOrderTransactionService.createOrderAndDeduct(member, ticketDate, performance, unitPrices, request)
  ┌──────────────────────────────────────────────────────────────────────────┐
  │  [트랜잭션 없음]  회차·공연·단가는 위에서 읽은 값을 그대로 씀(재조회 없음)    │
  │  조회(누적 매수·할인)는 각자 자동 커밋, 쓰기는 맨 끝 SQL 한 문장              │
  │                                                                          │
  │  totalCount = sum(item.count)                                            │
  │          │                                                               │
  │          ▼                                                               │
  │  validateCumulativeLimit — 회차 누적 매수 검사 (maxPerPerson != null)     │
  │    reserved = sum(TicketPurChaseLog.count)                               │
  │      WHERE 같은 회원 AND 같은 ticketDate AND 주문 상태 IN (PENDING,SUCCESS) │
  │    └─ reserved + totalCount > maxPerPerson                               │
  │         → TicketException("해당 회차의 인당 최대 예매 수량을 초과…")         │
  │          │                                                               │
  │          ▼                                                               │
  │  totalPrice = sum(unitPrices[type] × item.count)                         │
  │    └─ 단가 없음 → TicketException("티켓 가격 정보를 찾을 수 없습니다")       │
  │          │                                                               │
  │          ▼                                                               │
  │  [discountId != null] 할인 적용                                           │
  │    PERCENT: totalPrice × (100 - value) / 100                            │
  │    FIXED  : max(0, totalPrice - value × totalCount)                     │
  │          │                                                               │
  │          ▼                                                               │
  │  [totalPrice > 0 && 결제 회원 name/phoneNumber 비어 있음]                  │
  │    → TicketException("유료 공연 결제에는 구매자 이름과 휴대폰 번호가 필요…")  │
  │      (아직 아무것도 저장하지 않은 시점)                                     │
  │          │                                                               │
  │          ▼                                                               │
  │  Order 생성(메모리) — 쓰기 전에 모든 필드를 채움                           │
  │    status=PENDING, member, performance, ticketDate                       │
  │    enableDate = ticketDate.enableDate 스냅샷 복제                        │
  │    recordBuyerInfo(요청의 buyerName/BirthDate/Email/PhoneNumber 그대로 —  │
  │      회원 정보로 대체하지 않음), recordReservationChannel                  │
  │    [할인 적용 시] applyDiscountSnapshot(type, value, discountName)        │
  │      discountName은 이름만 스냅샷 복제(discount id 자체는 저장하지 않음 —  │
  │      창작자가 이름을 바꾸거나 삭제할 수 있는 살아있는 데이터이므로)          │
  │    recordPaidAmount(totalPrice), recordDiscountAmount(정가 - totalPrice) │
  │    [totalPrice == 0] 무료 주문 → 결제 절차 없이 즉시 확정                   │
  │      confirmSuccess() (status = SUCCESS), updatePaidAt(now)              │
  │      (100% 할인으로 0원이 되는 경우도 동일하게 처리)                        │
  │  OrderMemberSnapshot(회원 정보 스냅샷), 타입별 TicketPurChaseLog도 메모리에   │
  │          │                                                               │
  │          ▼                                                               │
  │  orderStockPort.insertOrderDeductingStock(order, snapshot, logs, total)  │
  │    = OrderStockJdbcAdapter, 데이터 변경 CTE 한 문장(자동 커밋)             │
  │    WITH stock AS (UPDATE ticket_date                                     │
  │                   SET amount_left = amount_left - ?                      │
  │                   WHERE id = ? AND amount_left >= ? RETURNING id)        │
  │       , new_order    AS (INSERT INTO orders ... FROM stock RETURNING id) │
  │       , snapshot     AS (INSERT INTO order_member_snapshot ... new_order)│
  │       , purchase_log AS (INSERT INTO ticket_pur_chase_log ... unnest(배열))│
  │    SELECT order_id FROM new_order                                        │
  │    └─ 0행(재고 부족) → stock이 0행이라 INSERT도 전부 0행 — 아무것도 안 씀    │
  │         → TicketException("잔여 티켓이 부족합니다")                         │
  │    └─ 1행 → order.assignOrderId(id)                                      │
  │    회차 행 쓰기 잠금은 DB 안에서 이 문장이 도는 동안만 유지(앱 왕복 없음)      │
  └──────────────────────────────────────────────────────────────────────────┘
        │
        ▼  [쓰기 문장 자동 커밋 후 회원 락 해제 + 참조 카운트 0이면 캐시 키 삭제]
[totalPrice != 0] ticketOrderCacheService.setPurchaseToken(orderId)
  SET "order:purchase:{orderId}" "1" EX 600   ← Redis, TTL 10분
  결제 확인(confirm)에서 원자적 GET+DEL로 1회만 소비 가능
[totalPrice == 0] 토큰 발급 생략 — 이미 SUCCESS라 결제 확인 절차 자체가 필요 없음
        │
        ▼
TicketPurchaseResponse { orderId, status, paymentId,
                          productName, purchaseAmount, buyerName, buyerPhoneNumber, buyerEmail }
  ← 클라이언트에 반환 (paymentId, §1-1 참고)
  status=PENDING → 결제 진행 필요 (§2로)
  status=SUCCESS → 무료 주문, 결제 UI/confirm 호출 불필요
  productName = 공연명 + 총 매수(예: "마술피리 2매")
  buyerName/buyerPhoneNumber/buyerEmail = order의 예매자(실제 관람자) 정보가 아니라
    결제를 진행한 로그인 회원(member, 토큰 주인) 본인의 정보
```

**관련 컴포넌트**
- `PortOneAvailabilityGuard` — PortOne 서킷브레이커 상태를 확인해 OPEN이면 요청을 즉시 차단하는 공용 가드(§6-2-2)
- `MemberPurchaseLock` — 회원 id 키의 메모리 락(Caffeine + `ReentrantLock`, 참조 카운트로 키 삭제)으로 같은 회원의 예매를 순차 처리
- `TicketPurchaseService.validateAgeLimit` — 19세 이상 관람 공연만 본인인증 출생연도로 연 나이 검사. 본인인증/출생연도 없음은 428(관객·창작자 공통), 연령 미달은 400 AGE_RESTRICTED(관객·창작자 공통)
- `TicketOrderTransactionService` — 할인 적용·Order 생성을 메모리에서 하고, 재고 차감·주문·회원 스냅샷·구매
  로그 쓰기를 `OrderStockPort` 한 문장에 맡기는 서비스. `createOrderAndDeduct()`가 위 박스 안 순서 전체를 담당
- `OrderStockPort` / `OrderStockJdbcAdapter` — 회차 재고를 바꾸는 주문 쓰기(예매 생성, §3·§4·§6의 결제 실패·취소
  확정)를 PostgreSQL 데이터 변경 CTE 한 문장으로 자동 커밋하는 out port와 JDBC 구현. JPA를 거치지 않으므로
  생성·수정 시각, 예매자 휴대폰 암호화, 스냅샷 장르 JSON 변환을 직접 한다 — 엔티티에 컬럼을 더하면 SQL도 같이
  고쳐야 하고, `StockWriteBehaviorIntegrationTest`가 저장된 행을 컬럼 단위로 확인한다
- `ticketOrderCacheService` — Redis 구매 토큰(`order:purchase:{orderId}`)을 발급·소비해 confirm의 중복
  호출을 막는 캐시 서비스
- `TicketPurChaseLog` — 주문 시점의 단가·티켓 타입·수량을 스냅샷으로 남기는 구매 로그 엔티티(재고 복원 시
  이 값을 그대로 되돌리는 데도 쓰임)
- `TicketPurchaseRequest` — `discountId`(선택) 외에 예매자 4개 필드(이름/생년월일/이메일/전화번호)를 전부
  필수로 받는다(`@NotBlank`/`@NotNull`, 이메일·전화번호 형식 검증, 컨트롤러 `@Valid`). `Order`에 `buyerName`/`buyerBirthDate`/`buyerEmail`/`buyerPhoneNumber`와
  `appliedDiscountName`/`discountAmount`로 각각 저장되어 `OrderListDto`에도 그대로 노출된다

### 1-1. `paymentId` — PortOne에 넘기는 결제 식별자는 orderId가 아니다

`Order` 생성 시 `PaymentIdGenerator.generate()`(`"order-" + UUID`)로 만든 불투명 값을
`Order.paymentKey`에 저장하고, `TicketPurchaseResponse.paymentId`로 클라이언트에 내려준다.
**클라이언트는 이 값을 그대로 `PortOne.requestPayment({ paymentId, ... })`에 넘겨야 한다** — `orderId`를
그대로 쓰면 PortOne 쪽에 그 결제 건이 존재하지 않아 이후 확인·취소·웹훅이 전부 어긋난다.

orderId와 paymentId는 서로 역산할 수 없는 별개의 값이라, 서버는 방향에 따라 다르게 변환한다:

| 상황 | 변환 |
|---|---|
| orderId만 아는 시점에 PortOne을 호출해야 함(§2 confirm, §3 cancel, §4 웹훅 내부 재조회, §6 배치) | `orderRepository.findPaymentKeyByOrderId(orderId)` |
| 웹훅으로 paymentId만 들어옴(§4) | `orderRepository.findOrderIdByPaymentKey(paymentId)` — 못 찾으면 로그만 남기고 건너뜀 |

`PaymentClientService`의 PortOne 호출 4종(`getPayment`/`confirmPayment`/`cancelPayment`/
`cancelPaymentByAdmin`)은 전부 `String paymentId`를 직접 받는다 — orderId로부터 내부적으로
포맷팅하지 않는다. 아래 다이어그램들의 `paymentClient.xxx(orderId, ...)` 표기는 편의상 orderId로
쓴 것이며, 실제로는 위 표의 변환을 거친 paymentId가 전달된다.

> **`OrderMemberSnapshot.genres`(Postgres `json` 컬럼)**: `@JdbcTypeCode(SqlTypes.JSON)`가 왜
> 필요한지는 문서가 아니라 그 필드의 코드 주석 참고. `OrderMemberSnapshotJsonPersistenceTest`가 실제
> Postgres로 read/write를 회귀 검증한다.

### 검증 차단 우선순위

| 단계 | 검증 항목 | 회원 락 |
|------|-----------|---------|
| 0 | PortOne 서킷브레이커 CLOSED/HALF_OPEN 아님(=OPEN, §6-2-2) | 획득 전 |
| 1 | items 비어있음 / 수량 0 이하 | 획득 전 |
| 2 | 지난 공연 날짜 · 공연/회차 불일치 · 연령 제한 · 예매 마감 시간 | 획득 전 |
| 3 | 인당 최대 예매수(요청 1건 기준) · 존재하지 않는 티켓 타입 | 획득 전 |
| 4 | 회원 락 대기 초과 / 인터럽트 | — |
| 5 | 회차 누적 매수 초과 | 보유 중 |
| 6 | 재고 부족 (원자적 차감, 쓰기 문장이 0행) | 보유 중 |

---

## 2. 결제 확인 (`POST /ticket/confirm`)

> 무료 주문(§1에서 `totalPrice == 0`)은 이미 SUCCESS로 확정되어 있어 이 엔드포인트를 호출할 필요가 없다.
> 클라이언트는 `TicketPurchaseResponse.status`를 보고 `PENDING`일 때만 결제 UI → confirm 흐름을 진행해야 한다.
> (호출하더라도 구매 토큰이 발급되지 않았으므로 `checkAndDeletePurchaseToken`이 false를 반환해 즉시 차단된다.)

```
POST /ticket/confirm  [로그인 필요, OrderStatusLock(orderId)]
        │
        ▼
[0차] PortOneAvailabilityGuard.assertAvailable()   ← 서킷브레이커 CLOSED/HALF_OPEN 아니면(=OPEN) 여기서 즉시 반환(§6-2-2)
        │
        ▼
paymentId → orderId 조회 → OrderStatusLock(orderId) 획득 (최대 30초 대기, 초과 시 TicketException)
        │
        ▼
[1차] ticketOrderCacheService.checkAndDeletePurchaseToken(orderId)   ← Redis Lua (원자적 GET+DEL)
  └─ false(토큰 없음) → TicketException("이미 처리된 주문이거나 결제 세션이 만료되었습니다")
        │
        ▼  토큰 소비 완료 — 이후 중복 confirm은 모두 위에서 차단됨
        │
        ▼
[2차] paymentTransactionService.getOrderStatus(orderId)
  └─ status != PENDING → TicketException("이미 처리된 주문입니다. 현재 상태: {status}")
        │
        ▼
memberService.securityMemberRead()
        │
        ▼
paymentClient.confirmPayment(orderId, paymentToken, amount, ...)   ← PortOne API
        │
        ▼  [try]
paymentTransactionService.confirmSuccess(orderId, memberId, paidAt, amount)
  ┌──────────────────────────────────────────────────────────────────────────┐
  │  orderRepository.findByOrderIdAndStatus(orderId, PENDING)               │
  │    └─ 없으면 → AlreadyProcessedOrderException (동시 처리 경쟁 조건)        │
  │          │                                                               │
  │          ▼                                                               │
  │  validateMember(order, memberId)   ← 주문 회원 일치 확인                  │
  │  validatePrice(amount, order.paidAmount)                                 │
  │    └─ 불일치 → TicketException("결제 금액이 일치하지 않습니다")              │
  │          │                                                               │
  │          ▼                                                               │
  │  order.confirmSuccess()   (status = SUCCESS)                            │
  │  order.updatePaidAt(paidAt)                                             │
  └──────────────────────────────────────────────────────────────────────────┘
        │
        ├─ [성공] → PaymentConfirmResponse { paymentId, orderId, status=SUCCESS, paidAmount, discountAmount }
        │
        └─ [catch TicketException — 금액 불일치]
                │
                ▼
           cancelPaymentByAdmin(orderId, amount)   ← PortOne 전액 자동 취소 (skipWebhook=true, §4 Cancelled 웹훅 안 옴)
             └─ PgProviderFailureException → TicketException("결제 취소중 PG사 오류가 발생했습니다.")
                │
                ▼
           confirmFailAndNotify(orderId)   ← 관리자 취소는 웹훅을 안 보내므로 여기서 직접 FAIL 확정(§9-2)
             └─ AlreadyProcessedOrderException → 다른 경로(PENDING 만료 등)가 먼저 확정, 조용히 넘어감
                │
                ▼
           PaymentConfirmResponse { paymentId, orderId, status=FAIL, paidAmount=0, discountAmount=0 }
           ※ 실제 결제가 완결되지 않았으므로 금액 필드는 항상 0
```

**관련 컴포넌트**
- `ticketOrderCacheService.checkAndDeletePurchaseToken` — Redis Lua 스크립트로 GET+DEL을 원자적으로 실행,
  같은 구매 토큰이 두 번 소비되지 않게 함
- `paymentTransactionService` — 주문 상태 조회(`getOrderStatus`)와 SUCCESS 확정(`confirmSuccess`)을
  담당하는 서비스. `confirmSuccess`는 회원 일치·금액 일치까지 한 트랜잭션에서 검증
- `PaymentClientService` — PortOne API(`confirmPayment`/`cancelPaymentByAdmin` 등)를 감싸는 클라이언트.
  `@CircuitBreaker`로 실패를 집계해 §6-2 서킷브레이커에 반영

---

## 2-1. 취소 예상 금액 조회 (`GET /order/ticket/{paymentId}/cancelable`)

취소 버튼을 누르기 전, 클라이언트가 지금 취소하면 얼마가 환불되는지 미리 조회하는 API다. §3의
`cancelAmount`는 이 조회 결과의 `expectedRefundAmount`와 정확히 일치해야 한다.

```
GET /order/ticket/{paymentId}/cancelable
        │
        ▼
PaymentService.previewCancelAmount(paymentId)
        │
        ▼
orderRepository.findOrderIdByPaymentKey(paymentId)로 orderId 변환
        │
        ▼
paymentTransactionService.calculateExpectedCancelAmount(orderId, memberId)
  └─ assertCancellable(orderId, memberId)   ← 회원 일치·SUCCESS 상태·구매 로그 존재·취소 가능 여부 검증
        │
        ▼
ticketOrderCacheService.setCancelPreview(paymentId, preview)   ← Redis에 TTL 10분으로 캐싱
        │
        ▼
CancelAmountPreviewResponse {
  paymentId,
  expectedRefundAmount     ← order.calculateRefundAmount(now) — 관람일까지 남은 일수 기준 환불 정책 적용
  currentCancelableAmount  ← 취소 전 결제 잔액(PortOne 취소 API의 잔액 일치 검증에 쓰이는 값)
  validForMinutes          ← 이 조회 결과가 실제 취소 처리에 유효한 시간(분) = 10
  cancelFeeAmount          ← currentCancelableAmount - expectedRefundAmount
  refundMethod             ← order.paymentMethod
  expectedRefundPeriod     ← RefundPeriodGuideResolver.describe(refundMethod)
  cancelableUntil          ← order.enableDate(공연/회차 시작 시각) — 이후로는 취소 불가
  cancelValidUntil         ← now + validForMinutes — 이 조회 결과로 실제 취소 처리를 할 수 있는 마감 시각
}
```

**관련 컴포넌트**
- `PaymentService.previewCancelAmount` — 조회+캐싱+응답 조립 진입점
- `PaymentTransactionService.calculateExpectedCancelAmount` — 예상 환불액·취소 가능 마감 시각 계산,
  취소 가능 여부 검증(`assertCancellable`) 재사용
- `TicketOrderCacheService.setCancelPreview` — Redis에 TTL(`CANCEL_PREVIEW_TTL_MINUTES`=10분)로 캐싱
- `CancelAmountPreviewResponse` — 위 9개 필드

---

## 3. 결제 취소 (`POST /ticket/cancel`)

```
POST /ticket/cancel  [로그인 필요, paymentId → orderId 조회 후 OrderStatusLock(orderId)]
  →  PaymentService.cancelPayment(request)   [메서드 자체엔 트랜잭션 없음]
        │
        ▼
── DB 없이 판단 가능한 검증 선실행 ──
PortOneAvailabilityGuard.assertAvailable()   ← 서킷브레이커 OPEN이면 즉시 반환(§6-2-2, 0원 취소도 함께 막힘)
MemberService.securityMemberRead()           ← SecurityContext 회원, DB 조회 없음
        │
        ▼
── 조회 검증 (각자 짧은 readOnly 트랜잭션) ──
OrderRepository.findOrderIdByPaymentKey(paymentId)
  └─ 없음 → TicketException("결제건을 찾을 수 없습니다")
PaymentTransactionService.getOrderStatus(orderId)   [readOnly]
  └─ status != SUCCESS → TicketException("결제 확인이 완료된 주문만 취소할 수 있습니다. 현재 상태: {status}")
PaymentTransactionService.assertCancellable(orderId, memberId)   [readOnly]
  ├─ 회원 불일치 → TicketException("주문 회원과 요청 회원이 일치하지 않습니다.")
  ├─ TicketPurChaseLog 없음 → TicketException("실제 구매 티켓 내역이 없습니다")
  └─ 티켓 수령 완료 / 공연 시작 → TicketException
        │
        ▼
TicketOrderCacheService.getAndDeleteCancelPreview(paymentId)   ← previewCancelAmount(GET) 시점 캐시 소비
  ├─ 없음 → TicketException("취소 예상 금액 조회가 필요합니다...")
  └─ preview.memberId != 요청 회원 → TicketException("취소 예상 금액을 조회한 회원과 ... 일치하지 않습니다.")
        │
        ├─ [expectedRefundAmount == 0] PortOne 미호출
        │     ┌─ PaymentTransactionService.confirmCancel(orderId, now, refund)  [트랜잭션 없음] ─┐
        │     │ [짧은 readOnly 트랜잭션]                                                    │
        │     │   order 조회, OrderStatusTransitionService.assertTransition(status, CANCEL)  │
        │     │   TICKET_MAIL(TICKET_CANCEL) outbox 행 준비(이메일 수신 동의 회원만)          │
        │     │ order.cancelOrder(cancelledAt, refund)   ← 분리된 주문에 메모리로 반영         │
        │     │ orderStockPort.releaseOrder(order, 읽은 상태, outbox 행)  ← CTE 한 문장, 자동 커밋 │
        │     │   claimed : UPDATE orders ... WHERE order_id=? AND status=읽은 상태  (선점)   │
        │     │   restore : 구매 로그 수량 합계(문장 시작 시점 값)                            │
        │     │   zeroed  : TicketPurChaseLog.count = 0                                     │
        │     │   stock   : 재고 + 합계 (공연 총좌석 넘으면 복원 안 함)                        │
        │     │   outbox  : 준비한 행 INSERT                                                │
        │     │   └─ 선점 0행 → 전부 0행(아무것도 안 씀) → TicketException("...다른 경로가 먼저…") │
        │     │   회차 행 잠금은 DB 안에서 문장이 도는 동안만                                  │
        │     └────────────────────────────────────────────────────────────────────────────┘
        │     return PaymentCancelResponse { status=CANCEL }
        │
        ▼ [expectedRefundAmount != 0]
PaymentClientService.getPayment(paymentId)   ← PortOne 재조회(트랜잭션 밖)
  ├─ PaymentRecordNotFoundException → TicketException("결제건을 찾을 수 없습니다.")
  └─ CancelledPayment / PartialCancelledPayment → TicketException("이미 취소된 주문입니다.")
        │
        ▼
PaymentClientService.cancelPayment(request, expectedRefundAmount, currentCancelableAmount, email, paymentId)
  ├─ PaymentRecordNotFoundException → TicketException("결제건을 찾을 수 없습니다.")
  └─ PgProviderFailureException → TicketException("결제 취소중 PG사 오류가 발생했습니다.")
        │
        ▼
┌─ PaymentTransactionService.confirmCancel(orderId, now)  [트랜잭션 없음, 쓰기 한 문장] ─┐
│   (위 0원 분기와 동일 — 실패 시 Transaction.Cancelled 웹훅이 보정, §4)      │
└───────────────────────────────────────────────────────────────────────────┘
        │
        ▼
PaymentCancelResponse { paymentId, status=CANCEL, refundAmount, cancelFeeAmount, refundMethod, ... }
```

**관련 컴포넌트**
- `PaymentService.cancelPayment` — 검증·PortOne 호출을 트랜잭션 밖에서 순서대로 진행하고 DB 쓰기만 `confirmCancel`에 위임하는 진입점
- `PaymentTransactionService.getOrderStatus` / `assertCancellable` — 상태·소유권·취소 가능 여부를 읽기 전용 트랜잭션으로 검증
- `PaymentTransactionService.confirmCancel` — FSM 전이 검증은 짧은 읽기 전용 트랜잭션, 상태 선점·구매 로그 0·재고 복원·CANCEL 확정·취소 메일 outbox는 `OrderStockPort.releaseOrder` 한 문장(자동 커밋)으로 처리
- `TicketOrderCacheService.getAndDeleteCancelPreview` — 취소 예상 금액 캐시를 원자적으로 소비(GET+DEL)
- `Order.calculateRefundAmount(asOf)` — 관람일까지 남은 일수 기준 환불 비율 계산(§9-1)

### 3-2. 관리자 대행 취소/환불 (`/admin/order/{orderId}/cancel`, `/admin/order/{orderId}/refund`)

```
POST /admin/order/{orderId}/cancel   (PENDING 전용)
  →  AdminOrderService.cancelPendingOrder(orderId)
        │
        ▼
PaymentTransactionService.getOrderStatus(orderId)   [readOnly]
  └─ status != PENDING → TicketException("PENDING 상태의 주문만 취소할 수 있습니다...")
        │
        ▼
PendingOrderCancellationService.tryExpirePendingOrder(orderId)   (§6과 동일 로직 재사용)
```

```
PATCH /admin/order/{orderId}/refund   (SUCCESS → CANCEL)
  →  AdminOrderService.refundOrder  →  PaymentService.adminCancelPayment(orderId, request)
     [OrderStatusLock(orderId), 메서드 자체엔 트랜잭션 없음]
        │
        ▼
── DB 없이 판단 가능한 검증 선실행 ──
PortOneAvailabilityGuard.assertAvailable()
MemberService.securityMemberRead()   ← 관리자, DB 조회 없음
        │
        ▼
── 조회 검증 (각자 짧은 readOnly 트랜잭션) ──
OrderRepository.findByIdWithMember(orderId)   ← 트랜잭션 밖에서 order.getMember()를 쓰므로 회원까지 함께 조회
  └─ 없음 → TicketException("주문을 찾을 수 없습니다")
order.getTicketOrderStatus() != SUCCESS → TicketException("결제 확인이 완료된 주문만 환불할 수 있습니다...")
PaymentTransactionService.validateForCancel(orderId, order.getMember().getId(), request.getAmount())   [readOnly]
  ├─ 구매 로그 없음 / 수령 완료 / 공연 시작 → TicketException
  └─ amount != order.calculateRefundAmount(now) → TicketException("취소 금액과 결제 금액이 일치하지않습니다")
        │
        ├─ [amount == 0] PortOne 미호출
        │     PaymentTransactionService.confirmCancel(orderId, now)   [트랜잭션 없음, 쓰기 한 문장]
        │     return PaymentCancelResponse { status=CANCEL, refundAmount=0 }
        │
        ▼ [amount != 0]
PaymentClientService.getPayment(paymentId)   ← PortOne 재조회(트랜잭션 밖)
  ├─ PaymentRecordNotFoundException → TicketException("결제건을 찾을 수 없습니다.")
  └─ CancelledPayment / PartialCancelledPayment → TicketException("이미 취소된 주문입니다.")
        │
        ▼
PaymentClientService.cancelPaymentAsAdmin(cancelRequest, amount, currentCancelableAmount, adminEmail, paymentId)
  (CancelRequester.Admin, 관리자 입력 사유)
  └─ PgProviderFailureException → TicketException("결제 취소중 PG사 오류가 발생했습니다.")
        │
        ▼
┌─ PaymentTransactionService.confirmCancel(orderId, now)  [트랜잭션 없음, 쓰기 한 문장] ─┐
│   (§3과 동일 — 실패 시 Transaction.Cancelled 웹훅이 보정, §4)              │
└───────────────────────────────────────────────────────────────────────────┘
        │
        ▼
PaymentCancelResponse { status=CANCEL, refundAmount, cancelFeeAmount, refundMethod, ... }
```

**관련 컴포넌트**
- `AdminOrderService.cancelPendingOrder` — PENDING 주문 관리자 취소를 `PendingOrderCancellationService`에 위임하는 얇은 래퍼
- `AdminOrderService.refundOrder` — 관리자 환불을 `PaymentService.adminCancelPayment`에 위임하는 얇은 래퍼
- `PaymentService.adminCancelPayment` — 관리자 환불 진입점(검증 → PortOne 관리자 취소 → `confirmCancel` 위임)
- `PaymentTransactionService.validateForCancel` — 취소 가능 여부와 요청 금액이 정책상 예상 환불액과 일치하는지 읽기 전용 트랜잭션으로 검증
- `PaymentClientService.cancelPaymentAsAdmin` — `CancelRequester.Admin`으로 PortOne 취소 요청

목록/상세 조회 API(`GET /admin/order/list`, `GET /admin/order/detail`)의 "할인금"은 `Order`가 할인
전 원가를 저장하지 않아서 나온 문제다. `Order.getOriginalPaidAmount()`(= `paidAmount + cancelAmount`,
취소로 금액이 옮겨가도 합은 보존됨)와 주문 생성 시점에 스냅샷된 `appliedDiscountType`/`appliedDiscountValue`를
바탕으로 `Order.estimateDiscountAmount()`가 원가를 역산해 할인금을 추정한다(`PERCENT`는
`원가 = 결제확정금액 × 100 / (100 − 할인율)`로 역산, `FIXED`는 저장된 값 그대로) — 정확한 원가 재현이
아니라 추정치임에 유의.

---

## 4. PortOne 웹훅 처리 (`POST /ticket/webhook`)

| 웹훅 이벤트 | 의미 | 서버 처리 |
|-------------|------|-----------|
| Transaction.Paid | 결제 완료 | PENDING → SUCCESS 처리 (금액 재검증). 금액 불일치·탈퇴 회원이면 DB·PortOne을 건드리지 않고 PENDING 만료 처리(§6)에 위임 + Slack 안내. FAIL/CANCEL이면 PortOne 재조회로 순서 역전 여부 검증(§4-1) |
| Transaction.Failed | 결제 실패 | DB는 바꾸지 않음. PENDING이면 Slack 안내만 적재하고 PENDING 만료 처리(§6)에 위임 |
| Transaction.Cancelled / Transaction.PartialCancelled | 결제/주문 취소 완료(전체·부분 동일 취급) | SUCCESS → CANCEL + 재고 복원 / PENDING → FAIL(드문 안전망, §6-b 참고) / FAIL이면 PortOne 재조회로 상태 불일치 검증(§4-1b) |

모든 웹훅은 동일한 주문에 대해 동시에 여러 이벤트가 들어와도 꼬이지 않도록 `OrderStatusLock(orderId)`
메모리 락으로 직렬화된다. 이 락은 §2 confirm, §3 cancel, §6 배치와 같은 키(orderId)를 쓴다 — §7-1 참고. 이미 최종 상태(SUCCESS/FAIL/CANCEL)인 주문은 재처리 없이 넘어간다(멱등성 보장) — 단,
Transaction.Paid가 FAIL/CANCEL 확정 후에 뒤늦게 도착한 경우와 Transaction.Cancelled가 FAIL 확정 후에
도착한 경우는 단순히 건너뛰지 않고 PortOne을 재조회해 상태가 실제로 어긋난 건 아닌지 확인한다(§4-1).
상태가 실제로 바뀌는 경우(SUCCESS 최초 확정 / FAIL 확정 / CANCEL 확정)마다 FCM 티켓 알림도 함께
발행된다(§4-2). PENDING 주문의 실패·만료 확정은 이 컨트롤러가 직접 하지 않고 §6의
`PendingOrderCancellationService`(딜레이큐·배치)가 맡는다 — 관리자 경로 취소(`cancelPaymentByAdmin`,
`skipWebhook=true`)는 웹훅을 보내지 않으므로 그쪽이 스스로 FAIL까지 확정한다.

```
POST /ticket/webhook
        │
        ▼
Svix 서명 검증 (webhook-id / timestamp / signature 헤더)
  └─ 실패 → WebhookVerificationException → 400 반환
        │
        ▼
PortOneAvailabilityGuard.assertAvailable()   ← 서킷브레이커 CLOSED/HALF_OPEN 아니면(=OPEN) 여기서 즉시 반환(§6-2-2)
  └─ OPEN → TicketException → catch(Exception e) → 500 반환 (PortOne 웹훅 재시도 유도)
     (서명 검증 "뒤"에 두는 이유: 위조 요청까지 500=재시도 유도로 응답하지 않기 위해서.
      Transaction.Failed처럼 PortOne을 호출하지 않는 타입도 타입 분기보다 앞이라 함께 막힌다)
        │
        ▼
rawBody → ObjectMapper.readValue(WebHookDto)
paymentId → orderRepository.findOrderIdByPaymentKey(paymentId) = orderId   (§1-1)
  └─ 못 찾음(Optional.empty) → 로그만 남기고 건너뜀 (알 수 없는 paymentId)
        │
        ▼
switch(type)
  │
  ├─ "Transaction.Paid"                                    → withWebhookLock(orderId, handleTransactionPaid)
  ├─ "Transaction.Failed"                                  → withWebhookLock(orderId, handleTransactionFailed)
  ├─ "Transaction.Cancelled" / "Transaction.PartialCancelled" → withWebhookLock(orderId, handleTransactionCancelled)
  │    (부분 취소도 매수 단위로 나누지 않고 동일한 핸들러로 주문 전체를 CANCEL 확정한다 — §4 하단 참고)
  └─ 그 외                                                  → 건너뜀 (debug 로그)

withWebhookLock: OrderStatusLock(orderId)으로 이벤트 직렬화 (최대 30초 대기) — confirm/cancel/배치와 같은 키
```

**관련 컴포넌트**
- `WebhookController` — Svix 서명 검증과 `catch (Exception e) → 500`(재시도 유도)을 담당하는 진입점
- `withWebhookLock` — `OrderStatusLock(orderId)`으로 같은 주문에 대한 웹훅 이벤트들을 직렬화(§7-1)

### Transaction.Paid

```
handleTransactionPaid(orderId, pgTimestamp)   ← pgTimestamp = 웹훅 본문 timestamp(PortOne이 보낸 이벤트 발생 시각)
        │
        ▼
getOrderStatus(orderId)
  ├─ SUCCESS  → 이미 처리, 건너뜀
  ├─ FAIL/CANCEL → verifyPaidAfterFinalized(orderId, status, pgTimestamp)   ← §4-1-a, PortOne 재조회로 순서 역전 검증
  └─ PENDING
          │
          ▼
     paymentClient.getPayment(orderId)   ← PortOne 실결제 정보 조회
       └─ PaymentRecordNotFoundException → 건너뜀 (경고 로그, 주문은 PENDING 유지 — 이후 배치가 정리)
          │
          ▼  instanceof PaidPayment?
       No  → 건너뜀 (에러 로그, 예상치 못한 타입)
       Yes → PaidPayment.amount.getTotal() = paidAmount
             PaidPayment.getPaidAt() = paidAt (Instant → Asia/Seoul LocalDateTime)
          │
          ▼
     orderRepository.existsByOrderIdAndMemberWithdrawn(orderId, DELETED)?  (DELETED 또는 member row 없음)
       Yes → DB·PortOne 둘 다 건드리지 않고 종료 — PENDING 만료 처리(§6)가 관리자 취소+직접 FAIL 확정까지 담당
        No │
          ▼
     paymentTransactionService.confirmSuccessAndNotify(orderId, paidAt, paidAmount, paymentMethod)
       ├─ [성공] → PENDING → SUCCESS + TICKET_NOTIFICATION(ACCEPT) outbox 발행(같은 트랜잭션, §4-2)
       ├─ [AlreadyProcessedOrderException] → confirm()과 경쟁 조건, 건너뜀
       └─ [TicketException — 금액 불일치]
               │
               ▼
          DB·PortOne 둘 다 건드리지 않고 PENDING 유지 — PENDING 만료 처리(§6)에 위임
          outboxEventPublisher.publish(PAYMENT_WEBHOOK_REORDER_SLACK, orderId·PENDING·Transaction.Paid·
            PG사 발생 시각·감지시각)   ← 실결제가 남아있는 채로 대기하므로 관리자에게 미리 안내
```

**관련 컴포넌트**
- `PaymentTransactionService.confirmSuccessAndNotify`/`confirmFailAndNotify`/`webhookConfirmCancelAndNotify`/
  `batchFailIfPending` — 상태 확정 원본 메서드 + FCM outbox 적재를 한 트랜잭션(재고를 되돌리는 셋은
  쓰기 한 문장)으로 묶는 wrapper(§4-2)

### 4-1. 상태 확정 후 뒤늦게 도착한 반대 웹훅 — 순서 역전·불일치 검증

PortOne 웹훅은 순서 도착을 보장하지 않는다. 실제로는 결제가 성공했는데 `Transaction.Cancelled`나
`Transaction.Failed`가 `Transaction.Paid`보다 먼저 도착해 주문이 이미 FAIL/CANCEL로 확정된 뒤,
뒤늦게 `Transaction.Paid`가 도착할 수 있다(4-1-a). 반대로 주문이 FAIL로 확정된 뒤 PortOne이
결제 취소를 보고하는 `Transaction.Cancelled`가 뒤늦게 도착할 수도 있다(4-1-b). 예전에는 이런
경우 그냥 "이미 처리된 주문"으로 조용히 건너뛰었는데, 그러면 PortOne과 DB가 어긋나는 정합성
불일치가 아무 흔적 없이 묻힐 수 있었다.

#### 4-1-a. FAIL/CANCEL 확정 후 뒤늦은 Transaction.Paid

```
verifyPaidAfterFinalized(orderId, finalizedStatus, pgTimestamp)
        │
        ▼
paymentClient.getPayment(orderId)   ← PortOne 재조회
  └─ PaymentRecordNotFoundException → INFO 로그(정상적인 뒤늦은 재시도) 후 종료
        │
        ▼  instanceof PaidPayment?
     Yes → ⚠️ ERROR 로그("웹훅 순서 역전 의심 ... 수동 확인 필요(정산/환불)")
           toSeoulTimestamp(pgTimestamp)   ← 파싱 성공 시 Asia/Seoul 문자열, 실패 시 원본 문자열, null/빈 문자열이면 null
           └─ OutboxEventPublisher.publish(PAYMENT_WEBHOOK_REORDER_SLACK, orderId·주문상태·웹훅타입·PG사 발생 시각·감지시각)
                ← 관리자 Slack 알림(OUTBOX_CDC_FLOW_DEV.md 참고)
           ※ 상태는 자동으로 되돌리지 않는다 — FAIL/CANCEL 확정 시점에 이미 재고 복원·환불 계산
             등 부수효과가 실행된 뒤라, 자동 롤백은 재고 이중 차감 등 더 위험한 불일치를 만들 수 있다
     No  → INFO 로그(PortOne 상태도 결제 미완료로 일치, 정상) 후 종료
```

**관련 컴포넌트**
- `PaymentWebhookReorderSlackEvent` — outbox payload(orderId/orderStatus/webhookType/pgTimestamp/detectedAt)
- `PaymentWebhookService.toSeoulTimestamp` — 웹훅 `timestamp`를 Asia/Seoul 문자열로 변환, 파싱 실패 시 원본 문자열 유지
- `RabbitMqManager.buildPaymentWebhookReorderSlackMsg` — Slack 메시지 조립, `pgTimestamp`가 null이면
  본문에 "(누락)"으로 표시(`OUTBOX_CDC_FLOW_DEV.md` 참고)

#### 4-1-b. FAIL 확정 후 뒤늦은 Transaction.Cancelled

```
verifyCancelledAfterFailed(orderId, pgTimestamp)
        │
        ▼
paymentClient.getPayment(orderId)   ← PortOne 재조회
  └─ PaymentRecordNotFoundException → INFO 로그(PortOne에도 결제건 없음, 정상) 후 종료
        │
        ▼  isCancelled()?
     Yes → ⚠️ ERROR 로그("상태 불일치 의심 ... 수동 확인 필요(정산/환불)")
           └─ OutboxEventPublisher.publish(PAYMENT_WEBHOOK_REORDER_SLACK, orderId·FAIL·Transaction.Cancelled·
                PG사 발생 시각·감지시각)
     No  → INFO 로그(PortOne도 취소 미보고, 정상) 후 종료
```

4-1-a와 같은 이유로 상태는 자동으로 되돌리지 않는다 — FAIL 확정 시점에 이미 전액 환불 확정 등
부수효과가 끝난 뒤라 자동 롤백이 더 위험하다.

### 4-2. FCM 티켓 알림 발행

```
알림 대상
  ├─ 결제 실패(FAIL) 확정 → 경로와 상관없이 항상 PAYMENT_FAIL
  ├─ 결제 성공(PENDING→SUCCESS) → 웹훅이 먼저 잡아 DB에 아직 반영되지 않았을 때만 ACCEPT
  ├─ 결제완료→취소(SUCCESS→CANCEL) → 웹훅이 먼저 잡아 DB에 아직 반영되지 않았을 때만 MEMBER_CANCEL
  └─ 그 외 정상 절차(사용자 confirm(), 사용자·관리자 취소 confirmCancel) → 발행 안 함
  ※ 웹훅 변형은 조건부 UPDATE로 상태를 선점해야만 진행되므로 DB가 이미 바뀌어 있으면 발행되지 않는다

PaymentTransactionService.confirmFailAndNotify(orderId)   ← 예: Cancelled 웹훅의 PENDING 분기
        │
        ▼  [짧은 readOnly 트랜잭션 — 주문 읽기·전이 검증]
TicketAlarm.of(order, PAYMENT_FAIL)   ← 주문 알림을 켠 회원이면 TICKET_NOTIFICATION outbox 행도 함께 준비(ALARM_HISTORY_FLOW_DEV.md)
  ← 행만 만들고 저장하지 않음
        │
        ▼  [쓰기 한 문장 — orderStockPort.releaseOrder, §3 confirmCancel 상자와 같은 CTE]
상태 선점(PENDING → FAIL) + 구매 로그 0 + 재고 복원 + 위 outbox 행 INSERT, 자동 커밋
  └─ 선점 0행이면 outbox 행도 쓰지 않음
  (confirmSuccessAndNotify는 재고를 바꾸지 않아 기존대로 @Transactional 안에서 바로 publish)
        │
        ▼ (커밋 후 CDC → RabbitMQ, OUTBOX_CDC_FLOW_DEV.md 참고)
RabbitMqManager.processOutboxBatch() → case TICKET_NOTIFICATION → FcmNotificationSender.sendTicketNotificationsFromMq(events)
```

| 발행 메서드 | 원본 메서드 | 이벤트 타입 | 상태 전이 |
|---|---|---|---|
| `confirmSuccessAndNotify` | `confirmSuccess` | `ACCEPT` | PENDING → SUCCESS(웹훅 `Transaction.Paid`) |
| `confirmFailAndNotify` | `confirmFail` | `PAYMENT_FAIL` | PENDING → FAIL(§2 confirm 금액 불일치 직접 확정 / `Transaction.Cancelled`의 PENDING 분기, 드문 안전망) |
| `webhookConfirmCancelAndNotify` | `webhookConfirmCancel` | `MEMBER_CANCEL` | SUCCESS → CANCEL |
| `batchFailIfPending` | `failIfPending` | `PAYMENT_FAIL` | PENDING → FAIL(§6 `PendingOrderCancellationService` — PENDING 만료 정리, 관리자 취소 성공/기록 없음 두 분기 모두, 전액 환불) |

`batchFailIfPendingAndNotify`(§4 `Transaction.Failed`가 과거 호출하던 경로)는 더 이상 이 흐름에서
호출되지 않는다 — `Transaction.Failed`는 이제 상태를 바꾸지 않고 §6 PENDING 만료 처리에 위임한다(아래 참고).

outbox payload는 `AlarmNotificationEvent(recipientMemberId, subject, body, ORDER, orderId)`다 —
`TicketAlarm.toEvent(order)`가 결제·환불 금액으로 제목·본문을 채운다.

**관련 컴포넌트**
- `RabbitMqManager.beginAlarmProcessing`/`sendAlarm` — 1건씩 처리권을 잡으며 `alarm_history` 행을 함께 만들고 `FcmNotificationSender.sendAlarm`으로 발송
- `TicketAlarm.of` — 위 알림 발행과 같은 조건으로, 주문 알림 수신을 끈 회원이면 알림을 남기지 않음(전체 흐름은 `ALARM_HISTORY_FLOW_DEV.md` 참고)

**§2 `confirm()`의 SUCCESS 경로는 대상이 아니다** — 결제 확정 성공 시 `confirm()`은 위 wrapper가
아니라 원본 `confirmSuccess`를 직접 호출하고, 이후 뒤따라오는 `Transaction.Paid` 웹훅이 멱등성
분기(§4 상단 표)로 조용히 건너뛰므로 그 경로엔 알림이 발행되지 않는다. 다만 **금액 불일치 FAIL
경로는 대상이다** — `confirm()`이 관리자 취소 직후 `confirmFailAndNotify`를 직접 호출해 그 자리에서
PAYMENT_FAIL 알림까지 발행한다(§2) — 배경은 `PaymentTransactionService`의 wrapper 앞 클래스 주석 참고.

### Transaction.Failed

> **FAIL과 CANCEL 혼동 주의**: `Transaction.Failed`는 클라이언트가 PortOne SDK로 결제를 **시도했는데
> 결제 자체가 성사되지 않은 경우**(카드 승인 거절, 결제창에서 이탈, PG사 오류 등)에 오는 웹훅이다 —
> 즉 돈이 오간 적이 없다. 반면 `Transaction.Cancelled`(§4의 Transaction.Cancelled 섹션)는 **결제가
> 일단 성공한 뒤**에 취소된 경우다. 둘 다 최종적으로 "돈을 못 받는다"는 결과는 비슷해 보이지만,
> 우리 DB 상태는 전자가 `FAIL`, 후자가 `CANCEL`로 서로 다르게 남는다(§5 참고) — 이름이 비슷해 보여도
> "결제 시도 자체가 실패"(FAIL) vs "결제는 성공했는데 이후에 취소"(CANCEL)로 구분해서 봐야 한다.

`Transaction.Failed`는 더 이상 DB 상태를 바꾸지 않는다 — PENDING 주문의 FAIL 확정은 §6
`PendingOrderCancellationService`(딜레이큐·배치)가 PortOne에 결제 기록이 없을 때 직접 담당한다.
이 핸들러는 PENDING일 때만 관리자가 미리 알 수 있도록 Slack 안내를 적재하는 역할만 한다.

```
handleTransactionFailed(orderId, pgTimestamp)
        │
        ▼
getOrderStatus(orderId)
  └─ PENDING 아님(이미 처리) → 건너뜀 (알림 없음)
        │  PENDING
        ▼
outboxEventPublisher.publish(PAYMENT_WEBHOOK_REORDER_SLACK, orderId·PENDING·Transaction.Failed·
  PG사 발생 시각·감지시각)   ← FAIL 확정은 §6 PENDING 만료 처리가 뒤이어 담당
```

### Transaction.Cancelled (+ Transaction.PartialCancelled)

`handleTransactionPaid`가 PortOne에서 실결제 정보를 조회해 검증하듯, SUCCESS 분기도 PortOne에서 실제
취소 내역(`CancelledPayment`)을 조회해 `cancelledAt`·`cancelledAmount`를 추출한 뒤 검증·확정한다.

`Transaction.PartialCancelled`(매수 일부만 취소된 경우)도 §4 상단의 `switch(type)`에서 여기로 그대로
라우팅된다 — 별도의 부분 취소 상태나 부분 환불 금액 추적을 두지 않고, 부분 취소든 전체 취소든 주문을
동일하게 `CANCEL`로 확정한다. 환불액은 이미 `Order.calculateRefundAmount`가 취소 시점(관람일까지 남은
일수)에 따라 달라지므로, PortOne이 실제로 부분만 취소했더라도 그 시점에 PortOne이 보고한 실제 취소
금액(`cancelledAmount`)을 그대로 신뢰해 반영한다(§9-1과 동일한 원칙).

```
handleTransactionCancelled(orderId, pgTimestamp)
        │
        ▼
getOrderStatus(orderId)
  ├─ PENDING  → confirmFailAndNotify(orderId)   ← FAIL + 재고 복원 + 전액 환불 확정(§9-2)
  │             + 같은 쓰기 문장에서 TICKET_NOTIFICATION(PAYMENT_FAIL) outbox 적재 ← §4-2
  │             (관리자 경로 취소는 skipWebhook=true라 이 웹훅을 보내지 않으므로, 이 분기는 이제
  │              드문 안전망 경로다 — §6 참고)
  │
  ├─ SUCCESS
  │     │
  │     ▼
  │  paymentClient.getPayment(orderId)   ← PortOne 실제 취소 내역 조회
  │    └─ PaymentRecordNotFoundException → 건너뜀 (경고 로그)
  │     │
  │     ▼  instanceof CancelledPayment 또는 PartialCancelledPayment?
  │    (둘은 상속 관계가 아닌 별개의 형제 타입 — 하나만 확인하면 부분 취소 웹훅을 놓친다)
  │  둘 다 아님 → 건너뜀 (에러 로그, 예상치 못한 타입)
  │  둘 중 하나 → cancelledAt = getCancelledAt() (Instant → Asia/Seoul LocalDateTime)
  │              cancelledAmount = getAmount().getCancelled()
  │     │
  │     ▼
  │  webhookConfirmCancelAndNotify(orderId, cancelledAt, cancelledAmount)
  │    ┌────────────────────────────────────────────────────────────────────┐
  │    │  webhookConfirmCancel(...):                                       │
  │    │  status != SUCCESS → TicketException("취소 처리 불가 상태")           │
  │    │  expectedRefundAmount = order.calculateRefundAmount(cancelledAt)   │
  │    │    불일치 시 처리를 막지 않고 ⚠️ 에러 로그만 남긴다                    │
  │    │    (PortOne 쪽에서 이미 실제로 돈이 움직인 뒤이므로 PortOne이 보고한  │
  │    │     실제 금액을 그대로 신뢰 — §9-1 참고)                              │
  │    │  order.cancelOrder(cancelledAt, cancelledAmount)  (SUCCESS → CANCEL)│
  │    │  orderStockPort.releaseOrder — 한 문장(자동 커밋)으로:               │
  │    │    선점(SUCCESS일 때만) + TicketPurChaseLog 0 초기화(restoredCount)  │
  │    │    + 재고 복원 + TICKET_NOTIFICATION(MEMBER_CANCEL) outbox 적재      │
  │    │    선점 0행 → TicketException("취소 처리 불가 상태: 다른 경로가…")    │
  │    └────────────────────────────────────────────────────────────────────┘
  │
  ├─ CANCEL  → 이미 처리, 건너뜀
  ├─ FAIL    → verifyCancelledAfterFailed(orderId, pgTimestamp)   ← §4-1-b, PortOne 재조회로 상태 불일치 검증
  └─ 기타     → 경고 로그
```

**관련 컴포넌트**
- `webhookConfirmCancel` — PortOne이 실제로 확정한 취소 시각·금액을 그대로 신뢰해 `Order`를 SUCCESS →
  CANCEL로 확정하고 재고를 복원하는 메서드(읽기는 짧은 읽기 전용 트랜잭션, 쓰기는 `OrderStockPort.releaseOrder` 한 문장)

---

## 5. 주문 상태 전이

```
                 예매 성공
                    │
        ┌───────────┴───────────┐
        │                       │
   [totalPrice > 0]       [totalPrice == 0]
        │                       │
        ▼                       │
   ┌─ PENDING ─┐                │
   │           │                │
결제 확정      결제 실패 / 세션 만료  │
(confirm)     (Transaction.Failed 웹훅 / 배치)
   │           │                │
   ▼           ▼                ▼
 SUCCESS      FAIL ◀── (금액 불일치 등, §9-2 전액 환불)
   │
취소 요청
(cancel)
   │
   ▼
 CANCEL
```

| 상태 | 설명 |
|------|------|
| `PENDING` | 예매 완료, 결제 대기 중 (유료 주문만 거치는 상태) |
| `SUCCESS` | 결제 확정 완료 (유료: confirm/웹훅으로 도달, 무료: 예매 즉시 도달) |
| `FAIL` | **결제가 성공한 적이 없는** 경우 — 클라이언트가 PortOne SDK로 결제를 시도했는데 실패(카드 거절·이탈 등, `Transaction.Failed`)했거나, 세션 만료·금액 불일치로 확정 전에 정리된 경우. 재고 자동 복원, §9-2에 따라 전액 환불 확정(애초에 낸 돈이 없음) |
| `CANCEL` | **일단 결제는 성공한 뒤** 취소된 경우(`Transaction.Cancelled`/`PartialCancelled`, 또는 무료 주문의 즉시 취소). 재고 자동 복원, §9-1에 따라 일수 기반 환불 |

---

## 6. PENDING 주문 자동 만료 처리

구매(예매)는 성공했지만 10분 내에 결제 확인이 오지 않아 Redis 토큰이 만료되면, 그 이후 confirm은
즉시 차단된다. 단, Redis 토큰 만료만으로는 DB의 주문 상태가 PENDING으로 남아 있어 재고도 물려 있다.
이를 정리하는 처리는 **메인 경로**(Redis/Redisson delayed queue — 거의 실시간)와 **안전망**(Spring
Batch DB 스캔 — 1시간 주기) 두 겹으로 구성된다. 실제 취소/실패 확정 로직 자체는 두 경로가
`PendingOrderCancellationService` 하나를 공유 호출한다 — 로직이 두 군데 따로 존재하지 않는다.

### 6-a. 메인 경로 — Redis(Redisson) delayed queue

```
TicketPurchaseService.purchase()  (유료 주문만 — 무료 주문은 이미 SUCCESS 확정, 대상 아님)
  createOrderAndDeduct()의 쓰기 문장이 자동 커밋된 후
        │
        ▼
PendingOrderQueueProducer.offer(orderId)   ← 10분 지연으로 Redisson delayed queue에 적재
  redissonClient.getDelayedQueue(blockingQueue).offer(orderId, 10, MINUTES)
        │
        │  (10분 경과 — Redisson이 내부적으로 destination blocking queue로 이동)
        ▼
PendingOrderQueueConsumer  (전용 워커 스레드 N개, RBlockingQueue.take() 무한 대기)
  circuitBreakerRegistry.circuitBreaker("portOne").getState()
    └─ CLOSED 아님 → PendingOrderQueueProducer.offer(orderId, 1, MINUTES)로 재적재 후 다음 아이템으로
        │  CLOSED
        ▼
PendingOrderCancellationService.tryExpirePendingOrder(orderId)   ← §6-b와 완전히 동일한 메서드
```

**관련 컴포넌트**
- `PendingOrderQueueProducer`/`PendingOrderQueueConsumer` — Redisson delayed queue에 orderId를 적재/소비하는
  메인 정리 경로
- `PendingOrderCancellationService` — PENDING 만료 주문을 취소·정리하는 로직 본체. 메인 경로(delayed queue)
  컨슈머와 안전망 배치(§6-b)가 동일한 메서드를 공유 호출

- 처리 중 발생하는 모든 예외는 컨슈머 워커 루프에서 흡수한다(로그 + Sentry) — 워커 스레드가 죽으면
  메인 경로 전체가 멈추므로 절대 죽지 않게 한다. 흡수된 실패는 DB가 여전히 PENDING이므로 안전망
  배치(§6-b)가 뒤늦게 다시 잡아낸다.
- Redisson delayed queue는 Redis 서버 쪽에 데이터를 보관하므로 앱 재시작으로 유실되지 않는다.
  "만료된 항목을 destination queue로 옮기는" mover는 앱이 다시 `getDelayedQueue(...)`를 호출하는
  순간 재개된다. 다만 정확한 재개 지연폭 등 세부 동작은 `PendingOrderQueueIntegrationTest`로
  검증한다 — 이 가정이 어긋나는 최악의 경우에도 안전망 배치가 있어 방치 시간이 최대 1시간으로
  제한된다.

### 6-b. 안전망 — Spring Batch DB 스캔 (1시간 주기)

메인 경로가 놓친 것(Redis 데이터 유실, 컨슈머 다운타임 등)만 뒤늦게 잡아내는 역할이다. **1시간마다**
배치가 실행되어 **생성 후 1시간이 지난 PENDING 주문**을 일괄 정리한다. 메인 경로가 10분만에 처리하는
게 정상이므로, 이 cutoff(1시간)까지 PENDING으로 남아있다는 것 자체가 이미 비정상 상황이다.

- 각 건을 처리하기 전 §2/§3/§4와 동일한 `OrderStatusLock(orderId)` 락을 잡고, 락 안에서 PENDING 여부를
  재확인한 뒤에만 PortOne 취소 API를 호출한다(§7-1). PortOne에 실제 결제 기록이 있어 취소가 처리된
  경우도, 결제 기록 자체가 없는 경우도 — 관리자 경로 취소(`cancelPaymentByAdmin`)는 `skipWebhook=true`라
  Cancelled/Failed 웹훅이 오지 않으므로 — 모두 이 안에서 직접 FAIL로 확정한다.
- 메인 경로(§6-a)의 컨슈머와 이 배치가 같은 orderId를 동시에 건드릴 가능성이 있으므로, 락 획득은
  confirm/cancel/webhook의 blocking `lock.lock()`과 달리 **non-blocking** `tryLock(0, -1, SECONDS)`다
  — 못 잡으면 "다른 경로가 이미 처리 중"으로 보고 즉시 양보(skip)한다(§7-1 참고).

```
PendingOrderScheduler (@Scheduled cron="0 0 * * * *" — 매 정각)
        │
        ▼
pendingOrderJobListener.beforeJob()
  cutoff = LocalDateTime.now().minusMinutes(60)
  JobExecutionContext["cutoff"] = cutoff
        │
        ▼
PendingOrderPartitioner
  OrderAdvanceRepository.getMinMax(cutoff)   ← QueryDSL
    SELECT MIN(order_id), MAX(order_id)
    FROM orders
    WHERE ticket_order_status = 'PENDING'
      AND create_date < :cutoff
  │
  ├─ 대상 없음 → 빈 파티션 4개 (Worker 즉시 0건 종료)
  │
  └─ [minId, maxId] 를 4등분 → 파티션별 partitionMinId / partitionMaxId 설정

[4개 Worker 파티션 병렬 실행]
        │
        ▼
JdbcPagingItemReader<Long>  (pageSize=100, keyset pagination)
  SELECT order_id FROM orders
  WHERE  ticket_order_status = 'PENDING'
    AND  order_id BETWEEN :partitionMinId AND :partitionMaxId
    AND  create_date < :cutoff
  ORDER BY order_id ASC
        │  100건씩
        ▼
PendingOrderItemProcessor.process(orderId)   ← 얇은 위임, 실제 로직은 아래
  │
  ▼
PendingOrderCancellationService.tryExpirePendingOrder(orderId)
  │
  ▼
OrderStatusLock 선점 시도 — 키: orderId  (§2 confirm / §3 cancel / §4 webhook과 공유, §7-1)
  tryExecuteWithLock  (non-blocking)
    └─ 실패(다른 경로가 처리 중) → 즉시 스킵
  │
  ▼  [락 보유 중]
paymentTransactionService.getOrderStatus(orderId)   ← PortOne 호출 *전* 재확인
  └─ status != PENDING → 건너뜀
       (조회 시점과 이 처리 시점 사이에 confirm() 또는 웹훅이 먼저 상태를 바꿔놓은 경우 —
        여기서 걸러지므로 이미 끝난 결제를 PortOne에 잘못 취소 요청하지 않는다)
  │
  ▼  PENDING 확인됨
paymentClientService.cancelPaymentByAdmin(orderId, null)   ← PortOne 자동 취소 (CancelRequester.Admin,
  skipWebhook=true — 이 분기가 직접 FAIL을 확정하므로 뒤이은 Cancelled/Failed 웹훅을 PortOne이 보내지 않게 함)
  │
  ├─ [성공 — PortOne에 실제 결제 기록이 있어 취소 처리됨]
  │    → 아래 `batchFailIfPending(orderId)`로 직접 FAIL 확정 (웹훅이 오지 않으므로 여기서 끝낸다)
  │
  ├─ [PaymentAlreadyCancelledException]
  │    이미 취소된 결제건(앞선 실행이 취소 후 FAIL 확정에 실패했거나 다른 경로가 먼저 취소) — PortOne에
  │    결제 기록 자체는 있으므로 위 [성공]과 동일하게 직접 FAIL 확정으로 진행
  │
  ├─ [PaymentRecordNotFoundException]
  │    "PortOne에 결제건 자체가 없음" — 취소할 대상이 없으므로 직접 FAIL 확정으로 진행
  │    (☞ 6-1. 예매만 하고 실제 결제 프로세스를 타지 않은 주문의 핸들링)
  │
  ├─ [PaymentNotPaidException]
  │    "PortOne 결제가 아직 PAID 아님(READY)" — 승인 자체가 안 끝나 취소할 대상이 없으므로
  │    PaymentRecordNotFoundException과 동일하게 취급해 직접 FAIL 확정으로 진행 (☞ 6-1-1)
  │
  │    (위 세 분기 공통 후속 처리)
  │          │
  │          ▼
  │    paymentTransactionService.batchFailIfPending(orderId)
  │      findByOrderIdAndStatus(orderId, PENDING)
  │      ├─ 없음 (이미 처리됨 — 다음 실행에서 PaymentAlreadyCancelledException으로 재진입해 처리) → Optional.empty(), 스킵
  │      └─ 있음 → order.failPaymentWithFullRefund() (PENDING → FAIL, 전액 환불 확정 — §9-2)
  │                 orderStockPort.releaseOrder — 선점·구매 로그 0·재고 복원·PAYMENT_FAIL outbox를 한 문장으로
  │
  └─ [PaymentClientException] (그 외 PortOne 오류 — 타임아웃 등. PgProviderFailureException(§6-2 서킷
     브레이커 집계 대상)은 여기서 일부러 잡지 않고 그대로 전파 — 취소 성공 여부를 알 수 없는 상태에서
     true/false 단정이 더 위험하기 때문)
       TicketException으로 변환 → 이 건은 처리 중단
       → (배치 경로) skipLimit(파티션당 10건) 이내면 해당 건 스킵 (다음 배치 실행에서 재시도)
       → (메인 경로) 컨슈머가 catch해서 로그+Sentry만 남기고 다음 아이템으로 계속 진행
        │
        ▼  [finally: 락 해제]
  lock.isHeldByCurrentThread() → lock.unlock()
```

**관련 컴포넌트**
- `PendingOrderScheduler` — 매 정각 파티셔닝된 Spring Batch Job을 실행하는 안전망 스케줄러
- `PendingOrderPartitioner` — cutoff 이전 PENDING 주문의 `order_id` 범위를 조회해 4개 파티션으로 나누는
  Manager 스텝
- `PendingOrderItemProcessor` — Worker 스텝에서 읽은 orderId를 `PendingOrderCancellationService`로
  얇게 위임하는 프로세서

### 6-1. 예매만 하고 실제 결제 프로세스를 타지 않은 주문의 핸들링

관객이 `/ticket/purchase`로 좌석을 잡고 주문(PENDING)까지는 만들었지만, 이후 PortOne 결제창을 아예 열지
않았거나 결제창에서 이탈해 **PortOne 쪽에는 결제 시도 기록 자체가 없는** 경우가 있다. 이 상태에서 시스템이
나중에 PortOne에 "이 주문 취소해줘" 또는 "이 주문 상태 알려줘"라고 물어보면, PortOne은 "그런 결제건 없음"
이라고 응답한다(`PaymentNotFoundException`). 취소할 대상 자체가 없는 것뿐이므로 이는 오류가 아니라
**정상적으로 예상된 케이스**로 취급하고, PortOne 취소 호출만 생략한 뒤 나머지 처리(DB를 FAIL로 바꾸고 재고를
복원하는 것)는 그대로 진행한다.

이 케이스는 `PaymentClientService.translate()`에서 PortOne SDK의 `PaymentNotFoundException`을
`PaymentRecordNotFoundException`으로 변환해 식별하며, 호출부마다 아래와 같이 처리한다.

| 호출부 | 상황 | 처리 |
|--------|------|------|
| `PendingOrderCancellationService.cancelPaymentByAdmin` (§6-a 메인 경로 / §6-b 안전망 배치 공유) | PENDING 주문을 정리하려는데 PortOne에 결제 시도 기록이 없음 | 취소 호출만 건너뛰고 **`batchFailIfPending`으로 계속 진행** → PENDING → FAIL, 재고 복원 |
| `PaymentWebhookService.handleTransactionPaid` (§4, 웹훅) | `paymentClient.getPayment(orderId)` 조회 결과가 없음 | 처리할 결제 정보가 없으므로 **로그만 남기고 스킵** — 주문은 PENDING으로 남고, 이후 §6-a/§6-b가 정리 |
| `PaymentWebhookService.handleTransactionCancelled` (§4, 웹훅) | SUCCESS 상태 주문인데 `paymentClient.getPayment(orderId)` 조회 결과가 없음 | 처리할 취소 정보가 없으므로 **로그만 남기고 스킵**(이례적 케이스 — SUCCESS인데 PortOne 기록이 없다는 뜻이라 조사 대상) |
| `PaymentService.confirm` (§2) | 클라이언트가 `/ticket/confirm`을 호출했는데 `paymentToken`이 PortOne에 존재하지 않음 | `TicketException("결제건을 찾을 수 없습니다.")`으로 즉시 클라이언트에 실패 응답 — **DB는 PENDING 그대로 유지**, 이후 §6-a/§6-b가 정리 |
| `PaymentService.cancelPaymentByAdmin` / `cancelPayment` (§2, §3) | 금액 불일치 자동 취소, 또는 고객 취소 요청 시점에 PortOne 결제건이 없음 | `TicketException`으로 변환되어 호출자에게 그대로 전파 (관리자 확인 필요할 수 있는 경로이므로 조용히 넘기지 않음) |

> 즉, "PENDING 만료 처리(메인 경로/안전망)"와 "웹훅"은 이 케이스를 **정상 흐름의 일부**로 조용히
> 흡수해 최종적으로 주문을 FAIL 처리하지만, "confirm/cancel의 관리자·고객 취소 경로"는 **즉시 에러로
> 알려서** 잘못된 취소 요청이 조용히 묻히지 않게 한다. 결과적으로 confirm에서 실패한 주문도 PENDING
> 상태로 남아있다가 10분 뒤 메인 경로(정상 상황이라면) 또는 늦어도 1시간 뒤 안전망 배치가 동일한
> `PaymentRecordNotFoundException` 분기를 타면서 정리된다.

### 6-1-1. PortOne 수동 승인(Manual Confirmation)·READY 상태·`PaymentNotPaidError` 처리

**PortOne V2 결제 상태 값**: `READY`(준비/미승인) → `PENDING`(PG 진행 중) → (가상계좌인 경우)
`VIRTUAL_ACCOUNT_ISSUED` → `PAID`(승인 완료) / `FAILED`(실패) / `CANCELLED` / `PARTIAL_CANCELLED`.

**이 프로젝트는 "수동 승인" 채널로 동작한다.** §2의 `PaymentService.confirm()`이 호출하는
`paymentClientService.confirmPayment()`가 바로 PortOne의 수동 승인 API(`POST /payments/{paymentId}/confirm`)다.
클라이언트가 PortOne SDK로 결제 UI를 끝내도, 우리 서버가 `confirm()`으로 이 API를 태우기 **전까지는**
PortOne 쪽 결제 상태가 `READY`로 남아 있다 — 이 구간이 우리 DB 기준 `Order.PENDING`과 대응된다.

**`PaymentNotPaidError`**: PortOne 결제가 아직 `PAID`(승인 완료)가 아닌데, 승인 완료를 전제로 하는
작업(취소 등)을 요청하면 발생한다. SDK 예외는 `io.portone.sdk.server.errors.PaymentNotPaidException`이며
`CancelPaymentException`을 구현한다(`PaymentAlreadyCancelledException`과 동일한 계열) — 즉 우리가
`cancelPayment`/`cancelPaymentByAdmin`을 호출하는 모든 지점(§2 금액불일치, §3 고객취소, §4 웹훅 자동취소,
§6 배치, §9-2)에서 이론상 던져질 수 있다.

**`PaymentClientService.translate()`에 전용 분기가 추가됐다.** SDK의 `PaymentNotPaidException`을
도메인 예외 `com.yeogong.demo.payment.exception.PaymentNotPaidException`(`PaymentClientException`의
하위 타입)으로 변환해 호출부가 "아직 승인 안 된 결제라 취소가 무의미함"을 그 외 알 수 없는 PortOne
오류와 구분해서 잡을 수 있게 됐다(§6-2 표 기준으로는 여전히 "그 외" 갈래라 서킷브레이커 실패 집계에는
잡히지 않는다). `cancelPaymentByAdmin`을 호출하는 두 지점은 아래처럼 서로 다르게 반응한다 — 어느 쪽이든
**최종적으로는 "PENDING인 채로 §6-a/§6-b가 정리"로 수렴**하도록 설계했다.

| 호출부 | 상황 | 처리 |
|--------|------|------|
| `PendingOrderCancellationService.cancelPaymentByAdmin` (§6-a 메인 경로 / §6-b 안전망 배치 공유) | PENDING 주문의 PortOne 결제가 아직 `READY`(미승인) | `PaymentRecordNotFoundException`과 동일하게 취급 — 취소할 대상이 없으므로 **`batchFailIfPending`으로 계속 진행**하여 직접 FAIL 확정 |
| `PaymentService.cancelPaymentByAdmin` (§2 confirm 금액불일치) | 호출 시점에는 이미 PortOne이 `PAID`를 보고한 직후라 정상적으로는 발생하면 안 되는 상황(상태 불일치 의심) | `TicketException`으로 변환해 그대로 전파 — 이번 트랜잭션에서 FAIL을 확정 짓지 않고 주문을 **PENDING으로 남겨**, §6-1과 동일하게 10분 뒤 메인 경로(정상 상황) 또는 늦어도 1시간 뒤 안전망 배치가 위 분기를 타며 정리하도록 위임 |

**실제로 걸릴 수 있는 지점**: §6-a의 메인 경로(정상 상황이면 10분 후)가 가장 유력하고, 그마저 놓치면
§6-b의 안전망 배치(1시간 후)가 뒤를 잇는다(`PendingOrderCancellationService.cancelPaymentByAdmin`).
고객이 PortOne 결제 UI를 아예 안 열었거나 열었지만 `/ticket/confirm`(§2, 곧 PortOne 수동 승인 호출)이
한 번도 성공하지 못한 채 시간이 지나면, 이 주문을 취소하려 시도한다. 이때 PortOne 쪽 결제가:

- 아직 `READY`로 남아 있으면 → `PaymentNotPaidError` → 위 표대로 직접 FAIL 확정
- PG사 자체 타임아웃(보통 10~30분, PG마다 다름)으로 이미 `FAILED`로 자동 만료됐으면 → 이 경우 PortOne이
  정확히 어떤 예외로 응답하는지는 미확인(포트원 어시스턴트 답변도 "PG사별로 처리 방식이 다를 수 있다"고만
  안내함 — `PaymentNotPaidError`일 수도, 별도 오류일 수도 있다). `PaymentNotPaidError`가 아닌 다른
  예외라면 여전히 일반 `PaymentClientException` → `TicketException`으로 변환되어 (배치 경로) skipLimit
  내에서 스킵되고 다음 배치 실행에서 재시도되거나, (메인 경로) 컨슈머가 흡수하고 다음 아이템으로 넘어간다.

### 6-2. PortOne 장애 시 서킷브레이커 (resilience4j)

`PaymentCircuitBreakerConfig`가 `portOne`이라는 이름의 서킷브레이커 인스턴스를 하나 등록하고,
실시간 결제 경로(예매/confirm/cancel/webhook)와 배치 경로가 이 **하나의 인스턴스**를 공유한다.
설정값(`CircuitBreakerConfig`): `failureRateThreshold=50%`, `slidingWindowType=TIME_BASED`,
`slidingWindowSize=20`(초), `waitDurationInOpenState=30초`, `permittedNumberOfCallsInHalfOpenState=10`,
`automaticTransitionFromOpenToHalfOpenEnabled=true`.

**실패로 집계하는 예외는 `PgProviderFailureException` 하나로 좁혀뒀다** — PG사(결제대행사 자체, 카드사 등)가
보고한 오류만 서킷브레이커를 연다. `PaymentClientService.translate()`가 `CompletionException`의 원인을
세 갈래로 분류한다:

| 원인(cause) | 변환 결과 | 서킷브레이커 집계 |
|---|---|---|
| `PaymentNotFoundException` | `PaymentRecordNotFoundException` | 집계 안 함(정상 흐름에 가까운 케이스, §6-1) |
| `PgProviderException`(PortOne SDK) | `PgProviderFailureException` | **집계함** — 이것만 실패로 카운트 |
| 그 외(타임아웃 등) | `PaymentClientException` | 집계 안 함 |

`PaymentClientService`의 PortOne 호출 4종(`getPayment`/`confirmPayment`/`cancelPayment`/
`cancelPaymentByAdmin`) 전체가 `@CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)`로
감싸여 있어 이 분류가 모든 호출 경로에 동일하게 적용된다.

#### 6-2-1. 배치(안전망) — Job 진입 지점 게이트 / 메인 경로(delayed queue) — 아이템 단위 게이트

```
PendingOrderScheduler.runPendingOrderFailJob()   (안전망, 매 정각)
        │
        ▼
circuitBreakerRegistry.circuitBreaker("portOne").getState()
        │
        ├─ CLOSED 아님(OPEN/HALF_OPEN 등) → Job launch 자체를 하지 않고 즉시 리턴 (경고 로그만)
        │                                    다음 스케줄(1시간 뒤)에서 재확인
        │
        └─ CLOSED               → 기존과 동일하게 jobLauncher.run(...)
```

**관련 컴포넌트**
- `PaymentCircuitBreakerConfig` — resilience4j `portOne` 서킷브레이커 인스턴스 설정(§6-2에 상세 설정값)

- **배치 게이트는 Job 진입 지점 하나뿐이다** — Job 시작 후의 개별 실패는 `pendingOrderWorkerStep`의
  `skipLimit(10)`에 그대로 맡긴다. 왜 이 게이트가 필요한지는 `PendingOrderScheduler` 클래스 주석 참고.
- **메인 경로(delayed queue)는 게이트가 아이템 단위다** — `PendingOrderQueueConsumer`가 아이템을 꺼낼
  때마다 breaker 상태를 확인하고, CLOSED가 아니면 짧은 지연(1분)으로 재적재한 뒤 다음 아이템으로 넘어간다.
- breaker 상태는 실시간 트래픽(confirm/cancel/webhook)이 갱신한다 — 배치/메인 경로 둘 다 관찰만 하는
  소비자이며 CLOSED가 아닌 모든 상태를 스킵 대상으로 취급한다.

#### 6-2-2. 실시간 경로 — `PortOneAvailabilityGuard`로 각 진입점 맨 위에서 게이트

`com.yeogong.demo.ticket.service.PortOneAvailabilityGuard`(공용 컴포넌트)의 `assertAvailable()`
하나를, 관련된 모든 엔트리포인트의 **맨 위**(다른 로직보다 먼저)에서 호출한다. **CLOSED·HALF_OPEN이
아니면(=OPEN)** `TicketException("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요.")`을
즉시 던져 그 뒤의 락 획득·Redis 토큰 소비·
DB 조회·PortOne 호출을 전부 생략시킨다.

배치 게이트(§6-2-1)와 달리 HALF_OPEN도 통과시킨다 — 왜 그런지는 `PortOneAvailabilityGuard.assertAvailable`
메서드 주석 참고.

| 진입점 | 위치 | OPEN일 때 결과 |
|---|---|---|
| `TicketPurchaseService.purchase()` | 메서드 맨 첫 줄 | `TicketException` → 컨트롤러가 그대로 클라이언트 응답 |
| `PaymentService.confirm()` | 메서드 맨 첫 줄 | 〃 |
| `PaymentService.cancelPayment()` | 메서드 맨 첫 줄 | 〃 |
| `PaymentWebhookService.handleWebhook()` | 서명 검증(§4 2단계) **직후**, 파싱·타입 라우팅 전 | `TicketException`이 `WebhookController`의 `catch (Exception e)`까지 전파 → **500** → PortOne이 웹훅을 재시도 |

웹훅 게이트가 서명 검증 뒤에 있는 이유, 무료 주문 경로까지 함께 막는 과차단 트레이드오프, 배치
게이트(§6-2-1, CLOSED만 허용)와의 차이는 문서가 아니라 `PaymentWebhookService.handleWebhook`
2-1단계 주석과 `PortOneAvailabilityGuard` 클래스 주석 참고.

체크 직후 breaker가 OPEN으로 바뀌는 레이스 컨디션은 별도 방지 로직 없이 둔다 — 그 경우
resilience4j AOP 프록시가 `CallNotPermittedException`을 그대로 던지고, `GlobalExceptionHandler`의
전용 핸들러가 이를 503으로 변환한다(`TicketException`과 메시지 톤은 맞추되 상태 코드로 구분).
웹훅 경로는 이 핸들러를 타지 않는다(`WebhookController`가 로컬 `catch (Exception e)`로 먼저 잡아 500 처리,
의도한 재시도 유도 그대로 유지).

### 타임라인 (충돌 방지 설계)

```
t=0        구매 성공 — Redis 구매 토큰 SET (TTL 10분), DB PENDING,
           delayed queue에 orderId offer(지연 10분)
t=10min    Redis 구매 토큰 만료 — 이후 confirm 요청은 즉시 차단
           동시에 delayed queue 지연도 만료 — 컨슈머가 즉시 꺼내 처리(메인 경로, §6-a)
t=60min    안전망 배치 cutoff 기준 — 메인 경로가 어떤 이유로든 처리하지 못한 주문만 여기 포함됨
t=0~60min  안전망 배치가 매 정각 실행 — cutoff(1시간) 이전 PENDING만 처리
           (정상 상황이라면 메인 경로가 이미 t=10min에 처리를 끝냈으므로 안전망이 실제로 무언가
            잡아내는 것 자체가 이상 신호다)
```

| 타이밍 | Redis 구매 토큰 | 메인 경로(delayed queue) | 안전망 배치 |
|--------|-----------|--------------|--------------|
| 0 ~ 10분 | 살아있음 | 대기 중(delayed queue에 적재됨) | 미포함 (cutoff < 60분) |
| 10분 (정상) | 만료됨 | **즉시 소비 → FAIL + 재고 복원** | — |
| 10분 이후에도 여전히 PENDING(비정상) | 만료됨 | 처리 실패 상태(Redis 유실 등) | 60분 이후 **포함 → FAIL + 재고 복원** |

---

## 7. 재고·멱등성 보호 전략

| 계층 | 방법 | 역할 |
|------|------|------|
| 애플리케이션 (구매 유입량) | `RateLimitPolicy.TICKET_PURCHASE` 전역 버킷 | 티켓 오픈 시점 동시 몰림 완화 |
| 애플리케이션 (구매, 회원 단위) | `MemberPurchaseLock` 메모리 락 (회원 id 키, 단일 인스턴스 전제) | 같은 회원의 동시 예매 순차 처리 → 회차 누적 매수 검사가 한도를 넘기지 않음 |
| 데이터베이스 (구매) | `WHERE amount_left >= qty` 원자적 차감 쿼리 | 음수 재고 방지 최후 방어선 |
| Redis (결제 확인) | 구매 토큰 GET+DEL (`order:purchase:{orderId}`, TTL 10분) | 중복 confirm 차단 · 세션 만료 처리 (유료 주문만 발급) |
| 애플리케이션 (결제 상태 전이 전체) | `OrderStatusLock` 메모리 락 (orderId 키, 단일 인스턴스 전제) — confirm/cancel/관리자 환불/webhook/배치 공유 | 같은 주문에 대한 서로 다른 처리 경로의 동시 진입 자체를 차단 (§7-1) |
| 데이터베이스 (결제 상태 전이) | 조건부 UPDATE `WHERE order_id = ? AND ticket_order_status = ?` (`OrderRepository.updateStatusIfCurrent`) | 락이 못 막는 경우(인스턴스 2대 등)의 최종 방어선 — 늦은 쪽은 0행을 받아 재고 복원·알림 없이 끝남 (§7-1) |
| PortOne (외부 소스 재조회) | `paymentClientService.getPayment(orderId)` 재조회 — 우리 DB가 아닌 PortOne 실제 상태 확인 | 결제·취소를 확정 짓기 직전의 최종 확인 (§7-2) |

```
동시 요청 시나리오 1 (다른 회원 2명, 잔여 재고 1석)

  요청 A ─→ amount_left 1 >= 1 → 차감 성공 (amount_left = 0)
  요청 B ─→ amount_left 0 >= 1 → 반환 0 → TicketException("잔여 티켓이 부족합니다")

동시 요청 시나리오 2 (같은 회원, 인당 최대 2매, 1매씩 동시 3건)

  요청 1 ─→ 회원 락 획득 ─→ 누적 0 + 1 <= 2 → 주문 생성 → 커밋 → 락 해제
  요청 2 ─→ 락 대기 ─→ 획득 ─→ 누적 1 + 1 <= 2 → 주문 생성 → 커밋 → 락 해제
  요청 3 ─→ 락 대기 ─→ 획득 ─→ 누적 2 + 1 >  2 → TicketException("해당 회차의 인당 최대 예매 수량을 초과")
```

### 7-1. 주문 단위 락 통합 (`OrderStatusLock`, 키 = orderId) + 조건부 상태 UPDATE

```
사용자 confirm / cancel ── paymentId → orderId 조회 ─┐
관리자 환불 ───────────────────── orderId ───────────┤
PortOne 웹훅 ──────── paymentId → orderId 조회 ──────┼─▶ OrderStatusLock(orderId)   ← 같은 주문은 한 번에 하나
PENDING 만료(컨슈머·배치) ──────── orderId ───────────┘     (만료 처리만 기다리지 않는 시도)
                                                              │
                                                              ▼
                                  PaymentTransactionService 상태 전이 메서드
                                  UPDATE orders SET ticket_order_status = :to
                                   WHERE order_id = :id AND ticket_order_status = :from   (PK 인덱스)
                                    ├─ 1행 → 도메인 메서드로 나머지 필드 반영, 재고 복원, 알림
                                    └─ 0행 → 다른 경로가 먼저 바꿈 → 재고 복원·알림 없이 종료(롤백)
```

- `OrderStatusLock` — JVM 메모리 락(단일 인스턴스 전제). 예전 Redisson 락은 confirm/cancel이 paymentId,
  나머지가 orderId로 키가 갈라져 서로를 막지 못했다.
- `OrderRepository.updateStatusIfCurrent` — 락을 못 거친 동시 실행(인스턴스 2대, 대기 초과 후 재시도 등)에서도
  재고 복원이 두 번 일어나지 않게 하는 DB 최종 방어선.

### 7-2. PortOne 재조회 기반 최종 확인 — 락은 우리 시스템끼리만 지켜준다

§7-1의 락은 우리 애플리케이션 내부 처리 경로끼리의 동시 진입만 막아준다 — PortOne 쪽 실제 결제
상태는 이 락으로 통제되지 않으므로(웹훅 반영 지연), 돈이 실제로 움직이는 시점 직전·직후에는 락이
아니라 PortOne을 다시 조회해 최종 확인하는 지점들이 별도로 있다.

| 위치 | 조회 시점 | 확인하는 것 |
|---|---|---|
| §3 `cancelPayment` | PortOne 취소 API 호출 **직전** | 이미 `CancelledPayment`로 확정돼 있으면 중복 취소 요청을 보내지 않고 즉시 차단 |
| §4 `handleTransactionPaid`(PENDING) | `confirmSuccess` 호출 **전** | PortOne이 실제로 `PaidPayment`를 보고하는지, 실결제 금액·시각이 얼마인지 |
| §4-1-a `verifyPaidAfterFinalized`(FAIL/CANCEL 확정 후) | 뒤늦은 `Transaction.Paid` 수신 시 | 정말로 웹훅 순서가 역전된 건지(PortOne이 결제 완료를 보고하는데 우리만 FAIL/CANCEL인지) |
| §4-1-b `verifyCancelledAfterFailed`(FAIL 확정 후) | 뒤늦은 `Transaction.Cancelled` 수신 시 | PortOne이 실제로 취소를 보고하는데 우리만 FAIL인지 |
| §4 `handleTransactionCancelled`(SUCCESS) | `webhookConfirmCancel` 호출 **전** | PortOne이 실제로 처리한 취소 시각·금액(`CancelledPayment`) |
| §6-a/§6-b `PendingOrderCancellationService`(메인 경로/안전망 공유) | `cancelPaymentByAdmin` 호출 결과 | 결제 시도 기록 자체가 PortOne에 있었는지(`PaymentRecordNotFoundException` 여부로 판단) — 있든 없든 이 안에서 직접 FAIL 확정(웹훅에 위임하지 않음, `skipWebhook=true`) |

공통 원칙: 우리 DB는 "PortOne이 이렇게 알려줬다"의 기록일 뿐, PortOne 자체가 최종 소스 오브
트루스다 — 락(§7-1, 우리끼리 안 겹치게)과 이 재조회(PortOne과 실제로 같은 상태인지)는 서로 다른
층위의 방어다.

---

## 8. 클라이언트 연동 순서

### 8-1. 유료 공연

```
[클라이언트]                       [서버]                        [PortOne]
     │                               │                               │
     │── POST /ticket/purchase ──▶   │                               │
     │                         (재고 차감, orderId 발급, status=PENDING) │
     │◀── { orderId, status } ────── │                               │
     │                               │                               │
     │── PortOne SDK 결제 요청 ───────────────────────────────▶      │
     │                               │                    (결제 처리) │
     │◀── { paymentToken } ──────────────────────────────────────── │
     │                               │                               │
     │── POST /ticket/confirm ──▶    │                               │
     │   { orderId, paymentToken,    │                               │
     │     amount }                  │── confirmPayment ────────▶    │
     │                               │◀── ConfirmedPaymentSummary ── │
     │                         (금액 검증, DB SUCCESS)                │
     │◀── { status: SUCCESS } ────── │                               │
     │                               │                               │
     │                               │◀── Transaction.Paid 웹훅 ──── │
     │                         (멱등성 처리 — 이미 SUCCESS, 건너뜀)     │
```

### 8-2. 무료 공연 (또는 100% 할인)

```
[클라이언트]                       [서버]                        [PortOne]
     │                               │                               │
     │── POST /ticket/purchase ──▶   │                               │
     │                         (재고 차감, orderId 발급, status=SUCCESS)│
     │◀── { orderId, status } ────── │                               │
     │                               │                               │
     (결제 UI·PortOne 연동 전부 생략 — status=SUCCESS를 보고 바로 완료 처리)
```

### 8-3. 결제 취소 흐름 — 유료 주문

```
[클라이언트]                       [서버]                        [PortOne]
     │                               │                               │
     │── POST /ticket/cancel ──▶     │                               │
     │   { orderId, amount, reason } │── validateForCancel (예상 환불액 검증) │
     │                               │── getPayment (§3, 이미 취소됐는지 최종 확인) ────▶ │
     │                               │◀── Payment ──────────────────│
     │                               │── cancelPayment ─────────▶   │
     │                               │◀── CancelPaymentResponse ──── │
     │◀── { status: CANCEL } ─────── │                               │
     │                               │                               │
     │                               │◀── Transaction.Cancelled 웹훅 │
     │                    (PortOne 실제 취소 내역 조회·검증, DB CANCEL 처리, 재고 복원, FCM MEMBER_CANCEL 발행) │
```

### 8-4. 결제 취소 흐름 — 무료 주문(amount=0)

```
[클라이언트]                       [서버]                        [PortOne]
     │                               │                               │
     │── POST /ticket/cancel ──▶     │                               │
     │   { orderId, amount: 0,       │── validateForCancel           │
     │     reason }                  │── confirmCancel (PortOne 미호출, 즉시 DB 확정) │
     │◀── { status: CANCEL } ─────── │                               │
     │                          (웹훅 대기 없이 바로 최종 상태)          │
```

---

## 9. 환불 금액 정책 (`Order.calculateRefundAmount` / `Order.failPayment`)

취소로 얼마를 환불하는지는 "누가 취소를 발생시켰는지"에 따라 계산 방식이 완전히 다르다.

- **고객이 직접 취소**(예매 확정 후 마음이 바뀐 경우)는 공연 상세 페이지의 취소·환불 안내 표에 따라
  관람일까지 남은 일수 기준으로 환불 비율이 정해진다.
- **결제 자체가 완결되지 않은 주문**(결제 확인 도중 오류, 세션 만료 방치, 금액 불일치 등 시스템/관리자가
  개입해 정리하는 경우)은 고객이 실제로 값을 치른 적이 없으므로 예외 없이 전액 환불로 정리한다.

### 9-1. 고객 직접 취소(SUCCESS → CANCEL) — 일수 기반 차등 환불

`§3 결제 취소`와 웹훅의 `webhookConfirmCancel`이 이 경로다. `Order`는 두 개의 `cancelOrder` 오버로드를 갖는다.

```java
// Order.java
/** PortOne 검증 없이(예: 무료 주문) 스스로 계산해 즉시 확정 — confirmCancel(§3, 무료 주문)이 사용 */
public void cancelOrder() {
    LocalDateTime now = LocalDateTime.now();
    applyCancellation(now, calculateRefundAmount(now));
}

/** PortOne이 실제로 확정한 시각·금액을 그대로 반영 — webhookConfirmCancel(§4)이 사용 */
public void cancelOrder(LocalDateTime cancelledAt, long actualRefundAmount) {
    applyCancellation(cancelledAt, actualRefundAmount);
}
```

| 취소 시점 | 환불 비율 |
|---|---|
| 관람일 10일 전까지 | 100% |
| 관람일 9일~7일 전까지 | 90% |
| 관람일 6일~3일 전까지 | 80% |
| 관람일 2일 전~1일 전까지 | 70% |
| 관람일 당일 | 취소 불가 (`Order.assertCancellableAt`) |

**예외**: 예매 후 24시간 이내 + 관람일 3일 전까지의 취소는 위 비율과 무관하게 전액 환불된다
(`Order.isEarlyCancelWithinGracePeriod`).

위 표는 `payment.policy.RefundPolicy` enum(+ 유예시간 상수)에 정의돼 있고, `Order.
calculateRefundAmount`는 이 enum에 위임만 한다. 같은 값을 `GET /notice/refund-policy`
(`RefundPolicyResponse.current()`)로도 공개해, 앱 하드코딩 값·공지 문구·서버 실제 계산값이 서로
다른 소스로 어긋나지 않게 한다 — `NoticeService.getCancelRefundNotice`가 내려주는
`CANCEL_REFUND_PAID` 공지 문구에도 `RefundPolicy.describe()`가 자동으로 덧붙는다.

관람일까지 남은 일수는 시각을 그대로 빼는 것이 아니라 `ChronoUnit.DAYS.between(asOf.toLocalDate(),
enableDate.toLocalDate())`처럼 **날짜(자정 기준)끼리만** 비교한다 — 크리에이터 통계의 D-Day 집계
(`findDdayDiffs`)와 동일한 관례다. 즉 24시간 단위가 아니라 "달력상 며칠 차이인가"를 본다. 자정 근처
경계(예: 23:59 vs 00:01)에서는 몇 초 차이로 등급이 바뀔 수 있지만 의도된 동작이다.

`calculateRefundAmount(LocalDateTime asOf)`는 시각을 파라미터로 받는 `public` 메서드다 — `cancelOrder()`가
실제 취소를 확정하기 전, `cancelAt`이 아직 null인 시점에도(예: 취소 요청 검증 단계) 같은 정책으로 예상
환불액을 미리 계산할 수 있어야 하기 때문이다. 실제로 두 곳에서 재사용된다:

1. **`§3`의 `validateForCancel`** — PortOne 취소를 요청하기 *전* 단계. `LocalDateTime.now()`를 넘겨 고객이
   요청한 취소 금액이 예상 환불액과 일치하는지 검증한다.
2. **`§4`의 `webhookConfirmCancel`** — PortOne이 실제로 취소를 확정한 뒤. `CancelledPayment`에서 추출한
   `cancelledAt`을 넘겨 **PortOne이 실제로 처리한 금액**(`actualCancelledAmount`)과 비교한다. 두 값이 다르면
   처리를 막지 않고 ⚠️ 에러 로그만 남긴 뒤, PortOne이 보고한 실제 금액을 그대로 `order.cancelOrder(cancelledAt,
   actualCancelledAmount)`에 반영한다 — 이 시점엔 이미 PortOne 쪽에서 돈이 움직인 뒤이므로 우리 쪽 계산이
   아니라 PortOne의 실제 처리 결과를 신뢰하는 것이 맞고, 불일치는 사후 조사 대상으로 로그만 남긴다.
   (`§3`과 `§4` 사이의 시간차는 통상 초 단위라 등급이 바뀌는 경우는 드물지만, 근본적으로는 두 계산이 서로
   다른 시각을 기준으로 하기 때문에 이론상 불일치할 수 있다는 것을 이 설계로 흡수한다.)

무료 주문(`§3-무료 주문` 분기, `confirmCancel` 사용)은 `paidAmount == 0`이므로 `calculateRefundAmount`의
결과가 비율과 무관하게 항상 0이 되고, PortOne 검증이 필요 없어 웹훅을 기다리지 않고 그 자리에서 확정한다.

### 9-2. 관리자/시스템 레벨 취소(→ FAIL) — 예외 없이 전액 환불

아래 네 경로는 모두 `Order.failPayment()`로 귀결되며, 이 경로는 고객이 실제로 결제를 완료한 적이 없는
경우이므로 일수 기반 계산을 적용하지 않고 **항상 전액 환불**(`cancelAmount = paidAmount`, `paidAmount = 0`)로
정리한다.

```java
// Order.java
public void failPayment() {
    this.ticketOrderStatus = TicketOrderStatus.FAIL;
    this.cancelAmount = this.paidAmount;
    this.paidAmount = 0L;
}
```

| 경로 | 상황 |
|---|---|
| `confirm()` 금액 불일치 → `confirmFailAndNotify` (§2) | PortOne 결제는 이뤄졌지만 DB 기대 금액과 달라 관리자 취소(`cancelPaymentByAdmin`, `skipWebhook=true`) 후 그 자리에서 직접 무효 처리 |
| Webhook `handleTransactionPaid` 금액 불일치·탈퇴 회원 (§4) | DB·PortOne을 건드리지 않고 PENDING 유지, §6-a/§6-b `PendingOrderCancellationService`에 위임(Slack 안내만 적재) |
| Webhook `handleTransactionCancelled`(PENDING 상태) → `confirmFailAndNotify` (§4) | 관리자 경로 취소는 웹훅을 보내지 않으므로 이 분기는 이제 드문 안전망 경로다 |
| §6-a/§6-b(`PendingOrderCancellationService`) → `batchFailIfPending` | PENDING 주문 만료 정리(메인 경로 10분 / 안전망 배치 1시간) — PortOne에 결제 시도 기록이 있어 취소한 경우·기록 자체가 없는 경우 모두 이 안에서 직접 FAIL 확정(§6-1) |

이 주문들은 `ticket_order_status = 'FAIL'`로 남고, 통계·정산 쿼리는 `SUCCESS`/`CANCEL`만 집계하므로
`paidAmount`가 0으로 정리되어도 매출 집계에는 애초에 영향이 없다 — 다만 주문 상세를 그대로 조회했을 때도
"전액 환불됨"이 정확히 보이도록 DB 값 자체를 정리해 둔다.

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `ticket/service/TicketPurchaseService.java` | `POST /ticket/purchase` — 예매 검증·락·재고 차감 오케스트레이션 |
| `ticket/service/TicketOrderTransactionService.java` | 회차 누적 매수 검사·할인 적용·Order 생성, 쓰기는 `OrderStockPort` 한 문장 |
| `payment/port/OrderStockPort.java`, `payment/adapter/OrderStockJdbcAdapter.java` | 재고를 바꾸는 주문 쓰기(예매 생성·결제 실패·취소 확정)를 데이터 변경 CTE 한 문장으로 자동 커밋, 알림 발행 대상이면 `TICKET_NOTIFICATION` outbox 행도 같은 문장에 적재(`ALARM_HISTORY_FLOW_DEV.md` 참고) |
| `ticket/service/MemberPurchaseLock.java` | 회원 단위 예매 순차 처리용 메모리 락 |
| `payment/service/PaymentService.java` | `confirm`/`cancelPayment`/`adminCancelPayment`/`previewCancelAmount` 등 결제 확인·취소 진입점(옛 `TicketPaymentService`) |
| `payment/service/PaymentWebhookService.java` | PortOne 웹훅 처리 진입점(`handleTransactionPaid` 등, 옛 `TicketPaymentService`에서 분리됨) |
| `payment/service/PaymentTransactionService.java` | `confirmSuccess`/`confirmFail`/`webhookConfirmCancel`/`batchFailIfPending`과 그 `...AndNotify` wrapper(옛 `TicketPaymentTransactionService`) |
| `payment/service/PortOneAvailabilityGuard.java` | 실시간 경로 서킷브레이커 게이트(§6-2-2) |
| `payment/controller/WebhookController.java` | Svix 서명 검증, 예외를 500으로 변환해 PortOne 재시도 유도 |
| `payment/dto/PaymentConfirmResponse.java`, `PaymentCancelResponse.java`, `CancelAmountPreviewResponse.java` | 결제 확인/취소/취소예상금액 응답 DTO |
| `payment/policy/RefundPolicy.java`, `RefundPolicyResponse.java` | 환불 비율 정책(§9-1) — 실제 계산·`GET /notice/refund-policy`·공지 문구 세 곳이 공유 |
| `payment/pending/PendingOrderCancellationService.java`, `PendingOrderQueueProducer.java`, `PendingOrderQueueConsumer.java` | PENDING 만료 처리 메인 경로(§6-a) |
| `payment/batch/PendingOrderScheduler.java`, `PendingOrderPartitioner.java`, `PendingOrderItemProcessor.java` | PENDING 만료 처리 안전망 배치(§6-b) |
| `config/PaymentCircuitBreakerConfig.java` | resilience4j `portOne` 서킷브레이커 설정값(§6-2) |
| `payment/service/PaymentClientService.java` | PortOne API 호출 4종 + 예외 변환(§6-1-1, §6-2) |
| `payment/entity/Order.java` | `cancelOrder`/`failPayment`/`calculateRefundAmount`/`getOriginalPaidAmount`(§9) |
| `fcm/service/FcmNotificationSender.java`, `alarm/event/AlarmNotificationEvent.java` | outbox 소비 후 실제 FCM 발송(§4-2, `ALARM_HISTORY_FLOW_DEV.md` 참고) |
