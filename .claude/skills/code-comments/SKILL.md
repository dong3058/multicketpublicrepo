---
name: code-comments
description: 코드 주석 검사 기준 — entity·service·repository 전용. 주석 정리·리뷰 요청 시 사용.
---
## 적용 대상
`@Entity`, `*Service`, `*Repository`·`*RepositoryImpl`·`*Advance*`만. controller·dto·config·util·batch·테스트는 손대지 않는다.

## 검사 항목
- [BLOCKER] 로직을 바꾸지 않았다
  - 통과: diff가 주석 줄만 포함. 버그로 보이는 코드는 보고만 함
- [BLOCKER] 남은 주석은 "왜" 또는 "이름으로 안 드러나는 역할"만 설명한다
  - 통과: 락·트랜잭션 경계·정합성 제약·의도적 우회 분기 같은 이유, 또는 부수효과·도메인 지식이 필요한 필드 설명만 있음
- [BLOCKER] 작업 이력 표기가 없다
  - 통과: `task.md N번`, `요청에 따라`, `커밋 XXX 참고` 같은 출처 문구 0건(설계 이유 본문은 유지)
- [WARN] 뻔한 CRUD·단순 위임·코드 직역 주석이 없다
  - 통과: `findById`·`save`·단순 getter 위 주석 없음. 단, 숨은 필터(soft delete, 소유권)가 있는 조회 주석은 유지
- [WARN] 같은 이유를 클래스와 메서드에 중복 설명하지 않는다
  - 통과: 더 구체적인 한 곳에만 있음
- [WARN] 현재 코드와 어긋난 주석이 없다
- [WARN] 이미 기준을 만족하는 주석은 다시 쓰지 않았다
