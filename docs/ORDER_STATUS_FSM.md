# 주문 결제 상태(TicketOrderStatus) 상태 머신

> 파일 위치: `docs/ORDER_STATUS_FSM.md`
> 관련 문서: [`docs/MEMBER_STATUS_FSM.md`](MEMBER_STATUS_FSM.md), [`docs/INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md)
> 설계 배경(왜 Reactor API를 `.block()`으로 쓰는지, 왜 PENDING→CANCEL이 없는지, 왜 부수효과를 FSM
> 밖에 두는지)은 문서가 아니라 `OrderStateMachineConfig`/`OrderEvent`/`OrderStatusTransitionService`의
> 클래스 주석에 있다.

## 상태 전이 규칙

```
PENDING --CONFIRM_SUCCESS--> SUCCESS   (confirmSuccess, 결제 확인 성공)
PENDING --CONFIRM_FAIL-->    FAIL      (결제 확인 실패 / 15분초과 배치정리 / 확정 전 PortOne 취소)
SUCCESS --CANCEL-->          CANCEL    (고객 취소 요청 / PortOne 취소 웹훅 확정)

FAIL, CANCEL 은 종료 상태
```

**관련 컴포넌트**
- `OrderStateMachineConfig` — 전이 규칙 선언(`@EnableStateMachineFactory`)
- `OrderStatusTransitionService.assertTransition` — 전이 허용 여부만 검증, 엔티티는 직접 갱신하지 않음
- `OrderEvent` — CONFIRM_SUCCESS/CONFIRM_FAIL/CANCEL

---

## 기존 가드와의 매핑

| 메서드 | 이전 | 이후 |
|---|---|---|
| `confirmSuccess()` | 원자적 조회 쿼리 자체가 가드 | 그대로 유지 — FSM 미적용 |
| `confirmFail()` | 가드 없음 | `assertTransition(status, CONFIRM_FAIL)` 추가 |
| `batchFailIfPending()` | 원자적 조회 쿼리 자체가 가드 | 그대로 유지 — FSM 미적용 |
| `confirmCancel()` | `if (status != SUCCESS) throw` | `assertTransition(status, CANCEL)`로 대체 |
| `webhookConfirmCancel()` | `if (status != SUCCESS) throw` | `assertTransition(status, CANCEL)`로 대체 |

각 메서드가 왜 FSM을 적용/미적용했는지는 `PaymentTransactionService`의 해당 메서드 주석 참고.
`TicketOrderTransactionService.createOrderAndDeduct()`의 무료 주문 즉시 확정도 FSM 범위 밖이다(이유는
그 코드의 주석 참고).

---

## 구현 구조

```
com.yeogong.demo.payment.entity.OrderEvent                  상태 전이 이벤트 (CONFIRM_SUCCESS / CONFIRM_FAIL / CANCEL)
com.yeogong.demo.config.OrderStateMachineConfig              전이 규칙 선언 (@EnableStateMachineFactory)
com.yeogong.demo.payment.service.OrderStatusTransitionService
                                                               assertTransition(currentStatus, event) — 엔티티는 건드리지 않고
                                                               허용 여부만 검증, 거부되면 예외
com.yeogong.demo.payment.exception.InvalidOrderStatusTransitionException
                                                               TicketException 하위 — GlobalExceptionHandler가
                                                               기존 TicketException 핸들러로 400 처리
```

## 호출부

| 호출부 | 이벤트 | 비고 |
|---|---|---|
| `PaymentTransactionService.confirmFail` | CONFIRM_FAIL | webhook(`handleTransactionPaid`/`handleTransactionCancelled`)이 호출 |
| `PaymentTransactionService.confirmCancel` | CANCEL | 무료 주문 즉시 취소 경로 |
| `PaymentTransactionService.webhookConfirmCancel` | CANCEL | PortOne 취소 웹훅(Transaction.Cancelled) 확정 |
