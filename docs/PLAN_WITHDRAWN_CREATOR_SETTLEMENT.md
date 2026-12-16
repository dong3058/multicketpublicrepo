# 탈퇴 창작자 공연의 정산 생성 누락 — 추후 작업 계획

> 상태: **해결됨(fix/performance)**. 정산 생성 배치를 시즌 기준(끝났고 `settled_at`이 빈 시즌, KOPIS 제외)으로 바꾸면서
> 공연 삭제 여부를 보지 않게 했다 — 탈퇴로 삭제 표시된 공연도 시즌이 끝나면 정산이 생성된다. 아래 1절은 해결 전 기록이다.

## 1. 문제 — 탈퇴 후에 만들어져야 할 정산이 생성되지 않음

```
창작자 탈퇴 요청  MemberService.delete()
  └─ 탈퇴 제한(MemberWithdrawalEligibilityService) 통과
       = 판매 중인 회차 없음 + 관람일이 남은 관객 예매 없음
        │
        ▼ (MQ 후처리)
PerformanceUpdateService.closePerformancesByMember()
  └─ closeForWithdrawal() → performance.deleted = true   ← 이미지·출연진 등은 남김
        │
        ▼
정산 생성 배치  SettlementScheduler → SettlementBatchConfig
  └─ 시즌 종료: performance_season.end_date <= now AND p.deleted = false (일반·오픈런 공통)
        │
        ▼
삭제 표시된 탈퇴 창작자 공연은 조회 조건에서 빠짐
  └─ 아직 settlement row가 없던 주문 → 정산이 영영 만들어지지 않음
```

| 경우 | 언제 생기나 |
|---|---|
| 시즌 종료 | 정산은 시즌 마지막 회차가 지난 뒤 자정 배치가 만든다(일반·오픈런 공통). 마지막 관람일 다음 날 0시 이후, 배치가 그 공연을 처리하기 전에 탈퇴하면 누락 |
| 공통 | 창작자가 공연 `end_date`를 마지막 회차보다 늦게 잡았다면, 탈퇴 가능일(마지막 관람일 다음 날)이 `end_date`보다 앞서 정산 생성 전에 탈퇴할 수 있음 |

참고: 지금은 `SettlementScheduler`의 `@Scheduled`가 주석 처리돼 있어 정산 배치 자체가 자동으로 돌지 않는다.

## 2. 검토한 해결 방향

```
A. 배치 조건에 예외 추가
   p.deleted = false
     → (p.deleted = false OR 창작자 member row 없음 / member_status = 'DELETED')
   ├─ 장점: 코드 변경 4줄(SettlementBatchConfig 쿼리 4개)
   └─ 단점: 창작자가 직접 지운 뒤 탈퇴한 공연도 같이 걸림, member 상태에 정산이 기대게 됨

B. 탈퇴 제한에 "정산 미생성" 조건 추가
   MemberWithdrawalEligibilityService
     └─ settlement row가 아직 없는 SUCCESS/CANCEL 주문이 있으면 탈퇴 불가
   ├─ 장점: 정산 배치는 그대로
   └─ 단점: 오픈런은 탈퇴 가능일이 다음 달 10일 이후로 밀림(안내 날짜 계산도 바뀜)

C. 오픈런 시스템 개편과 함께 처리 (권장)
   ├─ 오픈런에 "판매 종료" 상태를 두고, 종료 시점에 남은 기간 정산을 즉시 생성
   ├─ 탈퇴 제한은 "판매 종료 + 정산 생성 완료"를 기준으로
   └─ 공연 삭제 표시는 정산 생성이 끝난 뒤에만
```

## 3. 작업 시 확인할 것

- 정산 생성 배치가 삭제 표시를 기준으로 거르는 이유(창작자 직접 삭제 공연의 주문을 정산에서 빼려는 것인지) — 의도를 코드 주석으로 남길 것
- 탈퇴 제한의 탈퇴 가능일 안내(`WithdrawalEligibilityResponse.availableFrom`)가 새 기준과 맞는지
- 이미 탈퇴해 삭제 표시된 공연 중 정산이 누락된 주문이 있는지 — 배포 시점에 한 번 조회해 보정 필요 여부 판단

## 관련 파일

| 파일 | 역할 |
|---|---|
| `settlement/batch/SettlementBatchConfig.java` | 정산 대상 공연 조회 쿼리 4개(`p.deleted = false` 조건) |
| `settlement/batch/SettlementScheduler.java` | 정산 배치 실행(현재 `@Scheduled` 주석 처리) |
| `performance/service/PerformanceUpdateService.java` | `closeForWithdrawal()` — 탈퇴 창작자 공연 삭제 표시 |
| `member/service/MemberWithdrawalEligibilityService.java` | 탈퇴 제한 규칙과 탈퇴 가능일 계산 |
| `docs/SETTLEMENT_FLOW.md`, `docs/PERFORMANCE_FLOW.md` §4 | 정산·오픈런(시즌) 현재 흐름 |
