---
name: pr-writing
description: pr-writer 에이전트 전용 PR 검사 기준 — 작업 브랜치 → dev PR의 3문단 본문, dev → master 릴리즈 PR의 CHANGELOG 버전 승격. 메인 세션은 이 스킬로 PR을 직접 쓰지 않고 /pr 명령으로 pr-writer에 맡긴다.
---
## 공통
- [BLOCKER] master로 직접 push·병합하지 않는다. PR을 병합하지 않는다(사용자가 병합)
- [BLOCKER] 제목이 `type: 한글 요약` 형식이다(릴리즈는 `release: vX.Y.Z`)
- [BLOCKER] 본문 끝에 시스템이 지정한 PR 귀속 문구가 있다
- [WARN] 같은 head → base PR이 이미 열려 있으면 새로 만들지 않고 본문을 갱신한다(`gh pr edit`)

## 작업 브랜치 → dev
- [BLOCKER] 본문이 정확히 3문단이다: `## 내가 볼 것` / `## 클라이언트 개발자` / `## 기획자`
- [BLOCKER] "내가 볼 것"은 이 저장소의 기존 PR 형식 그대로다
  - 통과: `### 요약`(task.md 항목 번호 기준, 필요하면 흐름도·표) / `### 동작 변경` / `### 테스트`(실행 결과, 실행 못 한 테스트와 이유) / `### 리뷰 포인트`
- [BLOCKER] "클라이언트 개발자"는 추가·수정·삭제된 API 경로만 담는다
  - 통과: `### 추가` `### 수정` `### 삭제` 아래 `` `METHOD /실제/호출/경로` `` 한 줄씩, Swagger 그룹(v1/v2)·태그(`@Tag`)로 묶음. 수정은 경로 뒤에 바뀐 필드·파라미터 이름만 괄호로. 구현 설명 없음. 변경이 없으면 "API 변경 없음" 한 줄
  - 경로는 `ApiVersionPathConfig` 접두사 규칙을 적용한 실제 호출 경로(`springdoc.md`)
- [BLOCKER] "기획자"는 생성·수정·삭제된 로직을 업무 언어로 설명한다
  - 통과: `### 새로 생긴 동작` `### 바뀐 동작`(전 → 후) `### 없어진 동작`. 클래스·메서드·테이블명 없음. 사용자(관객·창작자·관리자)가 겪는 변화 위주. 해당 없는 소제목은 "없음"
- [WARN] API 계약이 바뀌었는데 `CHANGELOG.md`의 Unreleased에 항목이 없으면 본문 "리뷰 포인트"에 적고 보고한다(PR 에이전트가 고치지 않음)

## dev → master (릴리즈)
- [BLOCKER] 버전은 `changelog` 스킬 2-2로 계산했다
  - 통과: Added ≥ 1 → minor+1·patch 0 / Fixed만 → patch+1 / 둘 다 비면 승격·PR 없이 중단 / major는 사용자 명시 요청 때만
- [BLOCKER] 승격 커밋은 dev에 직접 push하지 않고 `chore/release-vX.Y.Z` 브랜치 → dev PR로 올린다
  - 통과: CHANGELOG.md만 바뀐 커밋 1개(`chore: CHANGELOG vX.Y.Z 릴리즈 승격`)
- [BLOCKER] 릴리즈 PR은 head `dev`, base `master`다(다른 브랜치면 자동 배포가 안 됨)
  - 통과: 본문에 버전, 승격된 CHANGELOG 섹션 원문, 포함 PR 목록(`git log master..dev --merges`), 선행 PR(승격 PR) 번호, "일반 병합(merge commit)으로 병합 — 스쿼시·리베이스 금지" 안내
- [WARN] `build.gradle`·Swagger 버전 동기화는 사용자가 요청할 때만

## 참고 (해당할 때만 읽을 것)
- API 경로 계산·변경 판정 → `.claude/reference/libs/springdoc.md`
- v1/v2 분기 판단 → `api-versioning` 스킬
