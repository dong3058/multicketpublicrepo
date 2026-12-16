---
name: api-versioning
description: API 계약 버전(/api/v1 ↔ /api/v2) 검사 기준 — 요청·응답 JSON 모양이 바뀌는 변경을 v2로 분기했는지, v1 계약을 지켰는지, CHANGELOG·semver와 섞지 않았는지. 컨트롤러·요청/응답 DTO를 바꾸거나 "v2로 분기해줘" 요청 시 사용.
---
기준은 동작이 바뀌었는지가 아니라 **클라이언트가 파싱·직렬화 코드를 고쳐야 하는가**(요청·응답 JSON의 모양)다.

## 검사 항목
- [BLOCKER] v1으로 나간 계약을 깨는 변경이 v1 경로에 그대로 들어가지 않았다
  - breaking(→ v2 분기 대상): 필드명 변경(`area` → `region`), 같은 필드의 타입·enum 값 집합 변경, 배열 원소 구조 변경, 필드 삭제, 필수 필드를 다른 키로 대체
  - 통과: 위 변경은 `/api/v2` 경로에만 있고 v1 응답·요청 모양은 그대로
- [BLOCKER] v2 분기는 정해진 방식으로 구현했다
  - 통과: v2 전용 컨트롤러(`*V2Controller`)가 `@RequestMapping("/api/v2/...")`으로 전체 경로를 직접 적고 `ApiVersionPathConfig.V2_CONTROLLERS`에 등록됨 / 서비스는 v1과 공유하고 응답 DTO(`*V2`)만 새로 만듦 / `SwaggerConfig` `v2` 그룹에 잡힘
- [BLOCKER] breaking 변경이 v1에 이미 들어가 있었다면 v1을 변경 전 모양으로 되돌렸다
  - 통과: 해당 PR 병합 직전 커밋의 DTO 모양과 v1이 같음
- [BLOCKER] 판단이 갈리는 변경을 혼자 단정하지 않았다
  - 애매한 경우: 특정 에러 코드값이 응답에서 완전히 사라짐 등
  - 통과: v1을 바꾸지 않은 채 "분기 여부 확인 필요"로 보고함(파이프라인에서는 진행자가 사용자에게 확인)
- [WARN] non-breaking 변경은 v2를 만들지 않고 v1에 반영했다
  - non-breaking: 필드 추가, 같은 구조에서 필터·정렬·추천 로직 변경, 상태코드·권한 분기 변경(JSON 구조 그대로), 내부 구현·쿼리·배치
- [WARN] CHANGELOG에는 적용 버전을 밝혔다
  - 통과: v2 분기 항목은 v2 경로로 적고 끝에 `(v2, v1은 기존 동작 유지)`. v1 경로로 "응답이 바뀌었다"고 쓰지 않음
- [WARN] API 경로 버전과 릴리즈 semver를 섞지 않았다
  - 통과: v2를 새로 연 것은 Added(minor). major는 v1 경로 자체의 계약이 깨져 클라이언트가 코드를 바꿔야 할 때만(`changelog` 2-2)

## 하지 않는 것
- v1 폐기·제거 시점 결정(운영 클라이언트가 없어 아직 다루지 않음)

## 참고 (해당 코드가 있을 때만 읽을 것)
- v2 컨트롤러·Swagger 그룹 구현, 실제 호출 경로 계산 → `.claude/reference/libs/springdoc.md`
