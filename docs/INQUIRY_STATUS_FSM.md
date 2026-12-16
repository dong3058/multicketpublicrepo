# 문의 상태(InquiryStatus) 상태 머신

> 파일 위치: `docs/INQUIRY_STATUS_FSM.md`
> 관련 문서: [`docs/MEMBER_STATUS_FSM.md`](MEMBER_STATUS_FSM.md), [`docs/ORDER_STATUS_FSM.md`](ORDER_STATUS_FSM.md)
> 설계 배경은 문서가 아니라 `InquiryStatus`/`InquiryService.updateInquiry`/`InquiryService.handleReject`의
> 클래스·메서드 주석에 있다.

## 상태 전이 규칙

```
PENDING --COMPLETE--> COMPLETED
PENDING --REJECT-->   REJECTED

COMPLETED, REJECTED 는 종료 상태
```

### 유형(InquiryType)별 부수효과

| 유형 | COMPLETE | REJECT |
|---|---|---|
| MEMBER_STATUS | `memberEvent`(필수)로 대상 회원에 상태 전이 적용 (APPROVE/FREEZE/UNFREEZE/BAN) | **대상 회원 row를 하드 삭제** |
| PERFORMANCE_CHECK / PERFORMANCE_DUPLICATE | `inquiryRefId` 공연을 soft delete | 없음 — 공연은 그대로 두고 문의만 닫힘 |
| GENERAL | 없음 | 없음 |

**관련 컴포넌트**
- `InquiryStatusTransitionService.transition` — 전이 검증 + `Inquiry.updateStatus()` 반영
- `InquiryService.updateInquiry` — 전이 검증 → 응답 기록(`recordResponse`) → 유형별 부수효과 순으로 처리
- `InquiryService.handleReject` — MEMBER_STATUS 반려 시 회원 row 하드 삭제 + `OutboxEventPublisher`로
  반려 안내 메일 이벤트 적재(CDC → RabbitMQ 경유, [`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md) 참고)

---

## 구현 구조

```
com.yeogong.demo.inquiry.InquiryStatus                       PENDING / COMPLETED / REJECTED
com.yeogong.demo.inquiry.InquiryEvent                         COMPLETE / REJECT
com.yeogong.demo.config.InquiryStateMachineConfig             전이 규칙 선언 (@EnableStateMachineFactory)
com.yeogong.demo.inquiry.service.InquiryStatusTransitionService
                                                                StateMachineFactory로 문의의 현재 상태를 복원 →
                                                                이벤트 전송 → 거부되면 예외, 승인되면 Inquiry.updateStatus()
com.yeogong.demo.inquiry.exception.InvalidInquiryStatusTransitionException
                                                                IllegalArgumentException 하위 — GlobalExceptionHandler가
                                                                기존 IllegalArgumentException 핸들러로 400 처리
```

## 호출부

| 호출부 | 비고 |
|---|---|
| `AdminController.updateInquiry` → `InquiryService.updateInquiry` | 관리자 전용. `InquiryUpdateRequest.event`(COMPLETE/REJECT) + `responseContent`(공통 필수) + MEMBER_STATUS·COMPLETE일 때만 `memberEvent` 필수, MEMBER_STATUS·REJECT일 때만 `rejectReason` 필수 |

---

## 다른 FSM 적용 영역 방어로직 감사

Inquiry에 FSM을 적용하면서 Member/Order 쪽에도 "상태 변경 메서드를 직접 호출하는 지점이 신선한
상태에 기반하는가"를 함께 점검했다. 결론과 근거는 각 호출부 주석에 남겼다:
`MemberAdvanceRepository.freezeMemberByEmail`, `MemberService.delete()`,
`TicketOrderTransactionService.createOrderAndDeduct()`, `Order.cancelOrder()`(0-arg, 죽은 코드).
실제 구멍이었던 건 `InquiryService.handleReject()`의 회원 삭제 경로뿐이었고, 그 재확인 가드는 그
메서드 주석 참고.
