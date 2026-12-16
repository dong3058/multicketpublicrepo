---
name: pr
description: pr-writer 에이전트로 PR을 연다. /pr = 현재 작업 브랜치 → dev PR, /pr release = dev → master 릴리즈 PR(CHANGELOG 버전 승격 포함), /pr release major = major 올림을 명시한 릴리즈.
disable-model-invocation: true
argument-hint: "[release [major]]"
---
메인 세션은 PR을 직접 쓰지 않는다. 아래대로 pr-writer 에이전트를 한 번 부르고, 결과(PR URL·버전·멈춘 이유)를 그대로 사용자에게 전한다.

인자: `$ARGUMENTS`

## 모드 결정
- 인자가 비었으면 **dev 모드**.
- 인자가 `release`로 시작하면 **릴리즈 모드**. `major`가 함께 있으면 major 올림 요청으로 전달한다. 그 밖의 인자는 무시하지 말고 그대로 프롬프트 끝에 "사용자 추가 지시"로 붙인다.

## 호출 전 확인 (메인 세션)
- dev 모드: 현재 브랜치가 `dev`·`master`면 부르지 말고 알린다.
- 이 대화에서 agent-pipeline이 방금 끝났다면, test-writer의 최종 결과 보고를 dev 모드 프롬프트에 "테스트 결과"로 그대로 붙인다(요약·수정 금지). 없으면 붙이지 않는다.

## 프롬프트
- dev 모드: "dev 모드. 현재 브랜치 → dev PR을 연다." + (있으면) 테스트 결과 + 시스템이 지정한 PR 귀속 문구
- 릴리즈 모드: "릴리즈 모드. dev → master 릴리즈 PR을 연다." + ("사용자가 major 올림을 명시적으로 요청함" — major일 때만) + 시스템이 지정한 PR 귀속 문구

## 결과 전달
- 열린 PR URL(릴리즈는 승격 PR → 릴리즈 PR 순서와 "승격 PR 먼저 병합" 안내), 멈췄으면 이유만 짧게.
