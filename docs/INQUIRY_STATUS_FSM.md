# 문의 상태(InquiryStatus) 상태 머신

> 파일 위치: `docs/INQUIRY_STATUS_FSM.md`
> 관련 문서: [`docs/MEMBER_STATUS_FSM.md`](MEMBER_STATUS_FSM.md), [`docs/ORDER_STATUS_FSM.md`](ORDER_STATUS_FSM.md)
> 설계 이유(`IN_PROGRESS`를 두지 않은 이유, REJECT 처리에 상태 선점 가드가 필요한 이유)는 `InquiryStatus`/`InquiryEvent`/`InquiryStateMachineConfig`/`InquiryService.handleReject`의 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 상태 enum | `InquiryStatus` — PENDING / COMPLETED / REJECTED |
| 이벤트 enum | `InquiryEvent` — COMPLETE / REJECT |
| 전이 규칙 선언 | `InquiryStateMachineConfig` (`@EnableStateMachineFactory(name = "inquiryStateMachineFactory")`) |
| 검증+반영 서비스 | `InquiryStatusTransitionService.transition(inquiry, event)` — 검증 통과 시 `Inquiry.updateStatus()`까지 같은 메서드가 수행(Order 쪽과 달리 호출부가 따로 반영하지 않음) |
| 전이 거부 시 예외 | `InvalidInquiryStatusTransitionException`(`IllegalArgumentException` 하위) → `GlobalExceptionHandler.handleIllegalArgumentException` → 400 |

## 상태 전이 규칙

```
PENDING --COMPLETE--> COMPLETED
PENDING --REJECT-->   REJECTED

COMPLETED, REJECTED 는 종료 상태
```

### 유형(InquiryType)별 부수효과 — `InquiryService.updateInquiry` → `handleComplete`/`handleReject`

| 유형 | COMPLETE | REJECT |
|---|---|---|
| `MEMBER_STATUS` | `request.memberEvent`(필수)로 대상 회원에 `MemberStatusTransitionService.transition` 적용(APPROVE/FREEZE/UNFREEZE/BAN). FREEZE면 `member.recordFreeze(ADMIN)`도 호출 | `request.rejectReason`(필수) 기록 후 대상 회원이 PENDING이 아니면 거부, PENDING이면 row 하드 삭제 + `MEMBER_REJECTED_MAIL` outbox 발행 |
| `PERFORMANCE_CHECK` / `PERFORMANCE_DUPLICATE` | `inquiryRefId` 공연을 `PerformanceUpdateService.deletePerformance`로 soft delete | 없음 — 공연은 그대로 두고 문의만 닫힘 |
| `GENERAL` | 없음 | 없음 |

공통: 전이 검증·반영 → `inquiry.recordResponse(admin, request.responseContent)`(응답자·응답내용·응답일자 기록) → 유형별 부수효과 순서로 처리한다. 이미 COMPLETED/REJECTED인 문의는 전이 단계에서 거부되어 부수효과(특히 REJECT의 회원 삭제)가 실행되지 않는다.

**관련 컴포넌트**
- `InquiryStatusTransitionService.transition` — 전이 검증 + `Inquiry.updateStatus()` 반영을 한 메서드에서 수행
- `InquiryService.updateInquiry` — 전이 → 응답 기록 → 유형별 부수효과 순서의 진입점
- `InquiryService.handleReject` — MEMBER_STATUS 반려 시 회원 PENDING 재확인 → row 하드 삭제 → `OutboxEventPublisher`로 반려 안내 메일 이벤트 적재(CDC → RabbitMQ 경유, [`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md) 참고)

## 요청 필드 — `PATCH /admin/inquiry/{id}` (`InquiryUpdateRequest`)

| 필드 | 필수 조건 |
|---|---|
| `event` | 항상 필수(COMPLETE/REJECT) |
| `responseContent` | 항상 필수 |
| `memberEvent` | MEMBER_STATUS + COMPLETE일 때만 필수 |
| `rejectReason` | MEMBER_STATUS + REJECT일 때만 필수 |

**관련 컴포넌트**
- `AdminController.updateInquiry` → `InquiryService.updateInquiry` — 관리자 전용 진입점

## 구현 구조

```
com.yeogong.demo.inquiry.InquiryStatus                        PENDING / COMPLETED / REJECTED
com.yeogong.demo.inquiry.InquiryEvent                          COMPLETE / REJECT
com.yeogong.demo.config.statemachine.InquiryStateMachineConfig 전이 규칙 선언 (@EnableStateMachineFactory)
com.yeogong.demo.inquiry.service.InquiryStatusTransitionService
                                                                 StateMachineFactory로 현재 상태를 복원 → 이벤트
                                                                 전송 → 거부되면 예외, 승인되면 Inquiry.updateStatus()
com.yeogong.demo.inquiry.exception.InvalidInquiryStatusTransitionException
                                                                 IllegalArgumentException 하위 — GlobalExceptionHandler가
                                                                 기존 IllegalArgumentException 핸들러로 400 처리
```

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `inquiry/InquiryStatus.java` | 상태 enum |
| `inquiry/InquiryEvent.java` | 이벤트 enum |
| `config/statemachine/InquiryStateMachineConfig.java` | 전이 규칙 선언 |
| `inquiry/service/InquiryStatusTransitionService.java` | `transition` — 검증 + 반영 |
| `inquiry/exception/InvalidInquiryStatusTransitionException.java` | 전이 거부 예외 |
| `inquiry/Inquiry.java` | 엔티티 — `updateStatus`/`recordResponse`/`assertWrittenBy` |
| `inquiry/InquiryService.java` | `updateInquiry`/`handleComplete`/`handleReject` — 전이·부수효과 진입점 |
| `inquiry/dto/InquiryUpdateRequest.java` | 요청 DTO — `event`/`responseContent`/`memberEvent`/`rejectReason` |
| `app/.../admin/AdminController.java` | `PATCH /admin/inquiry/{id}` |
| `member/domain/MemberEvent.java` | COMPLETE+MEMBER_STATUS에서 쓰는 회원 전이 이벤트(APPROVE/FREEZE/UNFREEZE/BAN) |
| `member/service/MemberStatusTransitionService.java` | `handleComplete`가 호출하는 회원 상태 전이 서비스 |
| `performance/service/PerformanceUpdateService.java` | `deletePerformance` — PERFORMANCE_CHECK/DUPLICATE COMPLETE의 soft delete |
| `app/.../inquiry/service/InquiryStatusTransitionServiceTest.java` | 전이 규칙 테스트 |
| `app/.../inquiry/InquiryServiceTest.java` | `updateInquiry` 부수효과 테스트 |
