# 회원 상태(MemberStatus) 상태 머신

> 파일 위치: `docs/MEMBER_STATUS_FSM.md`
> 관련 문서: [`docs/ORDER_STATUS_FSM.md`](ORDER_STATUS_FSM.md), [`docs/INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md)
> 설계 배경(왜 상태 머신으로 통일했는지, DELETED 편입 이력, Reactor API를 `.block()`으로 쓰는 이유,
> 초기 상태 결정이 FSM 밖인 이유)은 문서가 아니라 `MemberStatus`/`MemberEvent`/
> `MemberStateMachineConfig`/`MemberStatusTransitionService`의 클래스 주석에 있다.

## 상태 전이 규칙

```
                         ┌────────────────────────────┐
                         │   회원가입 (FSM 밖 — 초기값 결정)  │
                         └────────────────────────────┘
        일반 관객(OAuth) / 화이트리스트 이메일 도메인            creator 이메일가입 (비화이트리스트)
                    │                                          │
                    ▼                                          ▼
               [COMPLETE]                                  [PENDING]
                                                                │
                                                          APPROVE (관리자 승인)
                                                                │
                                                                ▼
                                                            [COMPLETE] ◀────┐
                                                                │           │
                                                            FREEZE       UNFREEZE
                                                                │           │
                                                                ▼           │
                                                             [FROZEN] ──────┘
                                                                │
                                          COMPLETE ──BAN──▶ [BANNED] ◀──BAN── FROZEN
                                          (BANNED: 종료 상태 — 나가는 전이 없음)
                                                                │
                                                            DELETE (회원 탈퇴)
                                                                │
                                                                ▼
                                                            [DELETED] (MQ 후처리가 member row를 하드 삭제 — 나가는 전이 없음)
```

| From | Event | To |
|---|---|---|
| PENDING | APPROVE | COMPLETE |
| COMPLETE | FREEZE | FROZEN |
| FROZEN | UNFREEZE | COMPLETE |
| COMPLETE | BAN | BANNED |
| FROZEN | BAN | BANNED |
| COMPLETE | DELETE | DELETED |

| 결정 | 내용 |
|---|---|
| 미정의 전이 | 위 표에 없는 조합(PENDING→FROZEN/BANNED/DELETED, COMPLETE→PENDING, BANNED→그 외, DELETED→그 외 등)은 전부 거부 |
| 가입 거절 | PENDING creator 반려는 이 상태 머신을 거치지 않고 회원 row 삭제로 처리([`INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md)) |

**관련 컴포넌트**
- `MemberStateMachineConfig` — 전이 규칙 선언(`@EnableStateMachineFactory`)
- `MemberStatusTransitionService.transition` — 전이 검증 + `Member.updateMemberStatus()` 반영까지 수행
- `MemberEvent` — APPROVE/FREEZE/UNFREEZE/BAN/DELETE

## 호출부

| 호출부 | 이벤트 | 비고 |
|---|---|---|
| `AdminService.changeMemberStatus` | 관리자가 지정 | `AdminMemberChangeRequest.event`(APPROVE/FREEZE/UNFREEZE/BAN만 허용). FREEZE면 `recordFreeze(ADMIN)` |
| `InquiryService.updateInquiry` (MEMBER_STATUS + COMPLETE) | 관리자가 지정 | `InquiryUpdateRequest.memberEvent`. FREEZE면 `recordFreeze(ADMIN)` |
| `MemberAdvanceRepository.freezeMemberByEmail` | FREEZE 고정 | 로그인 5회 실패(`LoginFilter`, `LOGIN_FAILURE`) 또는 비밀번호 재설정 인증 5회 실패(`MailService.checkAuthCodeForPasswordReset`, `PASSWORD_RESET_FAILURE`) 시 호출. 전이 후 `recordFreeze(reason)` |
| `MailService.unFrozenUser` | UNFREEZE 고정 | 이메일 인증코드로 본인 확인 후 해제 |
| `MemberService.delete` | DELETE 고정 | 회원 탈퇴(`DELETE /api/v1/member`) — 이후 MQ 후처리가 member row 하드 삭제([`ENTITY_DELETE_CASCADE.md`](ENTITY_DELETE_CASCADE.md) §1) |

| 결정 | 내용 |
|---|---|
| REJECT 경로 제외 | `InquiryService`의 MEMBER_STATUS + REJECT는 승인/거부가 아니라 회원 row 자체를 삭제하므로 이 상태 머신을 거치지 않음([`INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md)) |

## 관련 파일

| 파일 | 역할 |
|---|---|
| `member/domain/MemberStatus.java` | 상태 enum(PENDING/COMPLETE/FROZEN/BANNED/DELETED) |
| `member/domain/MemberEvent.java` | 전이 이벤트 enum(APPROVE/FREEZE/UNFREEZE/BAN/DELETE) |
| `member/domain/FreezeReason.java` | 동결 사유 enum(LOGIN_FAILURE/PASSWORD_RESET_FAILURE/ADMIN) |
| `config/statemachine/MemberStateMachineConfig.java` | 전이 규칙 선언(`@EnableStateMachineFactory`) |
| `member/service/MemberStatusTransitionService.java` | `transition()` — StateMachineFactory로 현재 상태 복원 → 이벤트 전송 → 거부 시 예외, 승인 시 `Member.updateMemberStatus()` |
| `member/exception/InvalidMemberStatusTransitionException.java` | `IllegalArgumentException` 하위 — `GlobalExceptionHandler` 기존 핸들러로 400 처리 |
| `member/domain/entity/Member.java` | `updateMemberStatus()`, `recordFreeze()`, `assertUnfreezable()` |
| `admin/service/AdminService.java` (`changeMemberStatus`) | 관리자 지정 전이 진입점 |
| `admin/dto/AdminMemberChangeRequest.java` | `event` 필드(APPROVE/FREEZE/UNFREEZE/BAN) |
| `inquiry/InquiryService.java` (`updateInquiry`) | MEMBER_STATUS + COMPLETE 전이 진입점, REJECT는 회원 row 하드 삭제(이 FSM 밖) |
| `inquiry/dto/InquiryUpdateRequest.java` | `memberEvent` 필드 |
| `member/repository/MemberAdvanceRepository.java` (`freezeMemberByEmail`) | FREEZE 고정 전이 + `recordFreeze(reason)` |
| `security/filter/LoginFilter.java` | 로그인 5회 실패 시 `freezeMemberByEmail(LOGIN_FAILURE)` 호출 |
| `mail/service/MailService.java` (`checkAuthCodeForPasswordReset`, `unFrozenUser`) | 비밀번호 재설정 5회 실패 시 FREEZE, 인증코드로 UNFREEZE |
| `member/service/MemberService.java` (`delete`) | DELETE 고정 전이, 이후 outbox로 탈퇴 후처리 발행 |
