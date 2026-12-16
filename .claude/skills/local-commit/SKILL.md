---
name: local-commit
description: committer-local 에이전트로 현재 변경을 커밋한다. 커밋 메시지는 로컬 Ollama LLM이 생성하고, git add/commit 자체는 스크립트(.claude/hooks/local-committer.ps1)가 코드 레벨로 수행한다 — 기존 committer(클라우드 LLM)/commit 스킬은 그대로 둔 로컬 대체 경로. "/local-commit"으로만 호출한다.
disable-model-invocation: true
---
메인 세션은 커밋을 직접 쓰지 않는다. 아래대로 committer-local 에이전트를 한 번 부르고, 결과를 그대로 사용자에게 전한다.

## 호출 전 확인 (메인 세션)
- 로컬 Ollama가 떠 있는지 확인(`curl -s -m 3 http://localhost:11434/api/tags`). 응답이 없으면 에이전트를 부르지 말고, "로컬 LLM(Ollama)이 꺼져 있다, 기존 /commit·커밋해줘(클라우드)를 쓰거나 Ollama를 띄우라"고 안내한다.
- 커밋할 변경이 없으면(`git status --porcelain` 비어 있음) 부르지 않고 알린다.

## 프롬프트
- "로컬 LLM으로 현재 변경을 커밋한다." + 시스템이 지정한 Co-Authored-By 트레일러 문구

## 결과 전달
- 커밋 해시·제목 목록, 시크릿 의심으로 멈춘 파일 목록, 실패했다면 이유. 요약·수정 없이 에이전트 보고 그대로.

## 커밋 type 규칙
- 버킷이 "테스트"(경로가 `/src/test/` 또는 파일명이 `Test.java`)면 type은 항상 `test`, 버킷이 "문서"(`docs/` 또는 `CHANGELOG.md`)면 항상 `docs` — 로컬 LLM이 diff 내용만 보고 다르게(예: `feat`) 판단해도 스크립트(`local-committer.ps1`)가 강제로 덮어쓴다. 버킷 분류 자체가 이미 파일 성격을 확정하므로 LLM의 자유 판단보다 그 결과를 우선한다.
- 이 강제가 없던 버전에서 테스트 파일만 묶인 커밋이 `feat:`로 잘못 분류된 적이 있어 추가했다.

## 알려진 한계
- 커밋 메시지 품질(특히 `type`을 뺀 summary/what/how/why)은 로컬 모델(기본값: Ollama의 `hf.co/dong3058/qwen3.5_9b_coder_commiterAndPr_v1:latest`, `LOCAL_AGENT_MODEL` 환경변수로 교체 가능) 성능에 좌우된다. 형식이 자주 깨지면 기존 `/commit`(클라우드)으로 돌아간다.
- 구현 순서 버킷 분류(포트→adapter→서비스→컨트롤러→테스트→문서)는 경로 패턴 기반 휴리스틱이라 committer(클라우드)의 실제 판단보다 거칠 수 있다.
