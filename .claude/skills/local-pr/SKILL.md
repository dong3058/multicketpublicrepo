---
name: local-pr
description: pr-writer-local 에이전트로 작업 브랜치 → dev PR을 연다(dev 모드만). 본문 생성은 로컬 Ollama LLM이, push·gh pr 생성/갱신 자체는 스크립트(.claude/hooks/local-pr-writer.ps1)가 코드 레벨로 수행한다 — 기존 pr-writer(클라우드 LLM)/pr 스킬은 그대로 둔 로컬 대체 경로. master 릴리즈는 다루지 않는다(기존 /pr release를 쓴다). "/local-pr"으로만 호출한다.
disable-model-invocation: true
---
메인 세션은 PR을 직접 쓰지 않는다. 아래대로 pr-writer-local 에이전트를 한 번 부르고, 결과를 그대로 사용자에게 전한다.

## 호출 전 확인 (메인 세션)
- 현재 브랜치가 `dev`·`master`면 부르지 말고 알린다.
- 로컬 Ollama가 떠 있는지 확인(`curl -s -m 3 http://localhost:11434/api/tags`). 응답이 없으면 에이전트를 부르지 말고, "로컬 LLM(Ollama)이 꺼져 있다, 기존 /pr(클라우드)을 쓰거나 Ollama를 띄우라"고 안내한다.
- 커밋되지 않은 변경이 있으면 부르지 말고 알린다(커밋은 committer-local 또는 committer의 일).
- "릴리즈"·"master"가 함께 요청됐으면 이 스킬로 부르지 말고 기존 `/pr release`로 안내한다 — pr-writer-local은 dev 모드만 지원한다.

## 프롬프트
- "로컬 LLM으로 dev PR을 연다." + 시스템이 지정한 PR 귀속 문구

## 결과 전달
- 열린/갱신된 PR URL·제목·action, 멈췄다면 이유만 짧게.

## 알려진 한계
- PR 본문 품질(3문단 형식 준수, API 경로 추출)은 로컬 모델(기본값: Ollama의 `hf.co/dong3058/qwen3.5_9b_coder_commiterAndPr_v1:latest`, `LOCAL_AGENT_MODEL` 환경변수로 교체 가능) 성능에 좌우된다. 형식이 자주 깨지면 기존 `/pr`(클라우드)으로 돌아간다.
- 클라이언트 개발자용 API 경로 섹션은 컨트롤러 diff와 `springdoc.md` 참고 자료를 로컬 모델에게 맡기므로, pr-writer(클라우드)의 정밀도보다 떨어질 수 있다 — 중요한 API 변경이 있는 PR은 결과를 한 번 더 확인한다.
