# 탈퇴 창작자 공연의 정산 생성 누락 — 해결 기록

> 파일 위치: `docs/PLAN_WITHDRAWN_CREATOR_SETTLEMENT.md`
> 관련 코드: `com.yeogong.demo.settlement.batch.*`, `com.yeogong.demo.performance.service.PerformanceUpdateService`, `com.yeogong.demo.member.service.MemberWithdrawalEligibilityService`
> 관련 문서: `docs/SETTLEMENT_FLOW.md`, `docs/PERFORMANCE_FLOW.md` §4

## 개요

| 항목 | 값 |
|---|---|
| 상태 | 해결됨(`fix/performance`) — 정산 생성 배치를 **회차(`ticket_date`) 단위**로 바꾸면서 공연 삭제 여부를 보지 않게 됨 |
| 채택안 | 검토했던 A/B/C 중 어느 것도 아님 — 조건 추가(A)·탈퇴 제한 추가(B) 없이 `p.deleted` 조건 자체를 쿼리에서 제거 |
| 미결 사항 | §3 "결정 필요 사항" 표 참고 |

## 1. 문제였던 흐름 (수정 전)

```
창작자 탈퇴 요청  MemberService.delete()
  └─ MemberWithdrawalEligibilityService.assertWithdrawable()
       = 관람일 안 지난 본인 SUCCESS 예매 없음 + 판매 중인 회차 없음
         + 관람일 안 지난 관객 SUCCESS 예매 없음
        │
        ▼ (MQ 후처리)
PerformanceUpdateService.closePerformancesByMember()
  └─ closeForWithdrawal() → performance.deleted = true
        │
        ▼
SettlementBatchConfig (수정 전 조건)
  └─ performance_season.end_date <= now AND p.deleted = false
        │
        ▼
삭제 표시된 탈퇴 창작자 공연이 조회 조건에서 빠짐 → settlement row 영구 누락
```

| 발생 조건 | 설명 |
|---|---|
| 시즌 종료 | 수정 전 정산은 시즌 마지막 회차가 지난 뒤 자정 배치가 생성(시즌 단위). 탈퇴 가능일(마지막 관람일 다음 날)이 배치 처리보다 먼저 오면 누락 |
| 공통 | 공연 `end_date`가 마지막 회차보다 늦게 설정된 경우도 같은 순서로 발생 가능 |

## 2. 현재 동작 (수정 후)

```
SettlementBatchConfig.ROUND_CONDITION  (ticket_date 테이블만 조회, 공연 조인 없음)
  ticket_date.settled_at IS NULL
  AND ticket_date.enable_date <= :now
  AND EXISTS (SELECT 1 FROM performance p
              WHERE p.id = ticket_date.performance_id AND p.kopis_id IS NULL)
        │  (p.deleted 조건 없음 — 시즌 종료도 보지 않음)
        ▼
PerformanceUpdateService.closeForWithdrawal(performanceId)
  performance.deleted = true
  ticketDatePort / favoritePort / blockPort .softDeleteAllByPerformanceId()
  └─ ticket_date 행 자체는 soft-delete 컬럼만 켜질 뿐 조회 대상에서 빠지지 않음
        │
        ▼
회차 일시(enable_date)가 지나면 삭제 표시 여부·시즌 종료 여부와 무관하게 정산 생성
```

| 비교 | 수정 전 | 수정 후 |
|---|---|---|
| 정산 단위 | 시즌(`performance_season.end_date`) | 회차(`ticket_date.enable_date`) |
| 공연 삭제 조건 | `p.deleted = false` (대상에서 제외) | 없음 |
| 탈퇴 창작자 공연 | 누락 가능 | 회차만 지나면 정산 생성 |
| `SettlementScheduler.run()` 자동 실행 | — | `@Scheduled` 주석 처리 상태(master 병합 전용, 수동 실행만) |

**관련 컴포넌트**
- `SettlementBatchConfig.ROUND_CONDITION` — 대상 판정을 회차 테이블로만 하고 공연·시즌 상태를 보지 않음
- `PerformanceUpdateService.closeForWithdrawal` — 탈퇴 시 공연을 삭제 표시하되 정산 대상 판정에는 영향 없음

## 3. 결정 필요 사항 (미확인)

| 항목 | 상태 |
|---|---|
| 기존 탈퇴 창작자 공연 중 정산 누락 주문의 배포 시점 보정(backfill) 실행 여부 | 미확인 — 코드·문서에서 실행 근거를 찾지 못함 |
| 오픈런 "판매 종료" 상태 도입(검토안 C, 탈퇴 제한을 "정산 생성 완료" 기준으로) | 채택 안 됨, 별도 설계로 남아있음 |
| `MemberWithdrawalEligibilityService`가 미생성 settlement 존재 여부를 탈퇴 제한 조건으로 보는지(검토안 B) | 미채택 확인됨(코드에 해당 조건 없음) — 적용 안 하기로 함 |

## 관련 파일

| 파일 | 역할 |
|---|---|
| `app/src/main/java/com/yeogong/demo/settlement/batch/SettlementBatchConfig.java` | 정산 대상 회차 조회 조건(`ROUND_CONDITION`) |
| `app/src/main/java/com/yeogong/demo/settlement/batch/SettlementScheduler.java` | 배치 실행 트리거(`@Scheduled` 주석 처리 상태) |
| `domain/src/main/java/com/yeogong/demo/performance/service/PerformanceUpdateService.java` | `closeForWithdrawal`/`closePerformancesByMember` — 탈퇴 창작자 공연 삭제 표시 |
| `domain/src/main/java/com/yeogong/demo/member/service/MemberWithdrawalEligibilityService.java` | 탈퇴 제한 규칙과 탈퇴 가능일 계산 |
