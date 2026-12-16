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

정의되지 않은 조합(PENDING→FROZEN/BANNED/DELETED, COMPLETE→PENDING, BANNED→그 외, DELETED→그 외 등)은 전부 거부된다.
가입 거절(PENDING creator 반려)은 이 상태 머신을 거치지 않고 회원 row 삭제로 처리한다 —
[`INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md) 참고.

**관련 컴포넌트**
- `MemberStateMachineConfig` — 전이 규칙 선언(`@EnableStateMachineFactory`)
- `MemberStatusTransitionService.transition` — 전이 검증 + `Member.updateMemberStatus()` 반영까지 수행
- `MemberEvent` — APPROVE/FREEZE/UNFREEZE/BAN/DELETE

---

## 구현 구조

```
com.yeogong.demo.member.domain.MemberEvent          상태 전이 이벤트 (APPROVE / FREEZE / UNFREEZE / BAN / DELETE)
com.yeogong.demo.config.MemberStateMachineConfig     전이 규칙 선언 (@EnableStateMachineFactory)
com.yeogong.demo.member.service.MemberStatusTransitionService
                                                       StateMachineFactory로 회원의 현재 상태를 복원 →
                                                       이벤트 전송 → 거부되면 예외, 승인되면 Member.updateMemberStatus()
com.yeogong.demo.member.exception.InvalidMemberStatusTransitionException
                                                       IllegalArgumentException 하위 — GlobalExceptionHandler가
                                                       기존 IllegalArgumentException 핸들러로 400 처리
```

## 호출부

| 호출부 | 이벤트 | 비고 |
|---|---|---|
| `AdminService.changeMemberStatus` | 관리자가 지정 | `InquiryUpdateRequest.memberEvent`. FREEZE면 `recordFreeze(ADMIN)` |
| `InquiryService.updateInquiry` (MEMBER_STATUS + COMPLETE) | 관리자가 지정 | FREEZE면 `recordFreeze(ADMIN)` |
| `MemberAdvanceRepository.freezeMemberByEmail` | FREEZE 고정 | 로그인 5회 실패(`LoginFilter`, `LOGIN_FAILURE`) 또는 비밀번호 재설정 인증 5회 실패(`MailService`, `PASSWORD_RESET_FAILURE`) 시 호출. 전이 후 `recordFreeze(reason)` |
| `MailService.unFrozenUser` | UNFREEZE 고정 | 이메일 인증코드로 본인 확인 후 해제 |
| `MemberService.delete` | DELETE 고정 | 회원 탈퇴(`DELETE /api/v1/member`) — 이후 MQ 후처리가 member row 하드 삭제([`ENTITY_DELETE_CASCADE.md`](ENTITY_DELETE_CASCADE.md) §1) |

`InquiryService`의 MEMBER_STATUS + REJECT 경로는 이 상태 머신을 거치지 않는다 — 승인/거부가 아니라
회원 row 자체를 삭제하기 때문이다([`INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md) 참고).
