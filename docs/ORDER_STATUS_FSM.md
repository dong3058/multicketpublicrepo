# 주문 결제 상태(TicketOrderStatus) 상태 머신

> 파일 위치: `docs/ORDER_STATUS_FSM.md`
> 관련 문서: [`docs/MEMBER_STATUS_FSM.md`](MEMBER_STATUS_FSM.md), [`docs/INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md), [`docs/TICKET_PURCHASE_FLOW_DEV.md`](TICKET_PURCHASE_FLOW_DEV.md)
> 설계 이유(Reactor API를 `.block()`으로 쓰는 이유, action에 부수효과를 넣지 않는 이유, PENDING→CANCEL을 정의하지 않는 이유)는 `OrderStateMachineConfig`/`OrderEvent`/`OrderStatusTransitionService`의 클래스 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 상태 enum | `TicketOrderStatus` — PENDING / SUCCESS / FAIL / CANCEL |
| 이벤트 enum | `OrderEvent` — CONFIRM_SUCCESS / CONFIRM_FAIL / CANCEL |
| 전이 규칙 선언 | `OrderStateMachineConfig` (`@EnableStateMachineFactory(name = "orderStateMachineFactory")`) |
| 검증 서비스 | `OrderStatusTransitionService.assertTransition(currentStatus, event)` — 허용 여부만 검증, 엔티티는 건드리지 않음 |
| 실제 반영 | 호출부가 `Order.confirmSuccess()` / `failPaymentWithFullRefund()` / `cancelOrder(LocalDateTime, long)`를 직접 호출 |
| 전이 거부 시 예외 | `InvalidOrderStatusTransitionException`(`TicketException` 하위) → `GlobalExceptionHandler.handleTicketException` → 400 |

## 상태 전이 규칙

```
PENDING --CONFIRM_SUCCESS--> SUCCESS   (confirmSuccess: 결제 금액 검증 통과)
PENDING --CONFIRM_FAIL-->    FAIL      (confirmFailAndNotify: 금액 불일치 / batchFailIfPending: PENDING 만료 배치 정리 /
                                         webhook Transaction.Cancelled의 PENDING 분기)
SUCCESS --CANCEL-->          CANCEL    (confirmCancel: 고객·관리자 취소 / webhookConfirmCancel: webhook Transaction.Cancelled의 SUCCESS 분기)

FAIL, CANCEL 은 종료 상태
PENDING --CANCEL--> 정의 안 함 (확정 전 취소는 CANCEL이 아니라 CONFIRM_FAIL로 처리 — 결제가 실제로 확정된 적이
                     없어 "취소"가 아니라 "실패"로 기록하는 기존 설계, 근거는 OrderEvent 클래스 주석)
```

## 호출부별 가드 방식

| 메서드 | 가드 방식 | FSM |
|---|---|---|
| `confirmSuccess` | `claimStatus(orderId, PENDING, SUCCESS)` 조건부 UPDATE | 미적용 — 선점 실패 시 `AlreadyProcessedOrderException` |
| `confirmFail` / `confirmFailAndNotify` | `assertTransition(status, CONFIRM_FAIL)` | CONFIRM_FAIL |
| `confirmCancel` | `assertTransition(status, CANCEL)` — 거부 시 `TicketException`(DB 상태 불일치)으로 재포장 | CANCEL |
| `webhookConfirmCancel` / `webhookConfirmCancelAndNotify` | `assertTransition(status, CANCEL)` — 거부 시 `TicketException`(처리 불가 상태)으로 재포장 | CANCEL |
| `batchFailIfPending`(`failIfPending`) | `findByOrderIdAndTicketOrderStatus(orderId, PENDING)` + `OrderStockPort.releaseOrder` 조건부 UPDATE | 미적용 — 0행이면 빈 `Optional` |
| `TicketOrderTransactionService.createOrderAndDeduct`(무료 주문, 총액 0) | 주문 생성 시점에 `order.confirmSuccess()` 즉시 호출 | FSM 범위 밖 |

## 호출 경로

| 진입점 | 호출 메서드 | 이벤트 |
|---|---|---|
| `PaymentService.confirm()` 금액 불일치 → `cancelPaymentByAdmin` 후 | `PaymentTransactionService.confirmFailAndNotify` | CONFIRM_FAIL |
| `PaymentWebhookService.handleTransactionCancelled` PENDING 분기 | `confirmFailAndNotify` | CONFIRM_FAIL |
| `PaymentService.cancelPayment()` / `adminCancelPayment()` | `confirmCancel` | CANCEL |
| `PaymentWebhookService.handleTransactionCancelled` SUCCESS 분기 | `webhookConfirmCancelAndNotify` | CANCEL |
| `PendingOrderCancellationService`(PENDING 15분 초과 만료 배치) | `batchFailIfPending` | FSM 미적용(조건부 UPDATE) |

`PaymentWebhookService.handleTransactionFailed`(Transaction.Failed)는 상태를 바꾸지 않고 PENDING 만료 처리(위 배치)에 위임한다(`TICKET_PURCHASE_FLOW_DEV.md` §4·§6).

## 구현 구조

```
com.yeogong.demo.payment.entity.TicketOrderStatus            PENDING / SUCCESS / FAIL / CANCEL
com.yeogong.demo.payment.entity.OrderEvent                   CONFIRM_SUCCESS / CONFIRM_FAIL / CANCEL
com.yeogong.demo.config.statemachine.OrderStateMachineConfig 전이 규칙 선언 (@EnableStateMachineFactory)
com.yeogong.demo.payment.service.OrderStatusTransitionService
                                                               assertTransition(currentStatus, event) — 엔티티는
                                                               건드리지 않고 허용 여부만 검증, 거부되면 예외
com.yeogong.demo.payment.exception.InvalidOrderStatusTransitionException
                                                               TicketException 하위 — GlobalExceptionHandler가
                                                               기존 TicketException 핸들러로 400 처리
```

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `payment/entity/TicketOrderStatus.java` | 상태 enum |
| `payment/entity/OrderEvent.java` | 이벤트 enum |
| `config/statemachine/OrderStateMachineConfig.java` | 전이 규칙 선언 |
| `payment/service/OrderStatusTransitionService.java` | `assertTransition` — 검증 전용 |
| `payment/exception/InvalidOrderStatusTransitionException.java` | 전이 거부 예외 |
| `payment/entity/Order.java` | `confirmSuccess`/`failPayment`/`failPaymentWithFullRefund`/`cancelOrder` 도메인 메서드 |
| `payment/service/PaymentTransactionService.java` | `confirmSuccess`/`confirmFail`/`confirmCancel`/`webhookConfirmCancel`/`batchFailIfPending`과 각 `*AndNotify`/`*AndMail` 변형 |
| `payment/service/PaymentService.java` | `confirm`/`cancelPayment`/`adminCancelPayment` — 사용자·관리자 API 진입점 |
| `payment/service/PaymentWebhookService.java` | `handleTransactionPaid`/`handleTransactionFailed`/`handleTransactionCancelled` — PortOne 웹훅 진입점 |
| `payment/pending/PendingOrderCancellationService.java` | PENDING 15분 초과 만료 배치 |
| `ticket/service/TicketOrderTransactionService.java` | `createOrderAndDeduct` — 무료 주문 즉시 확정(FSM 범위 밖) |
| `app/.../payment/service/OrderStatusTransitionServiceTest.java` | 전이 규칙 테스트 |
