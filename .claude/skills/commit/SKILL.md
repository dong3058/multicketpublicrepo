---
name: commit
description: 커밋 작성 검사 기준 — 시크릿, 메시지 형식, 커밋 분할. "커밋", "커밋해줘", "commit" 요청 시 사용.
---
## 검사 항목
- [BLOCKER] 스테이징 전 시크릿을 확인했다
  - 통과: `**/resources/**.yaml`·`docker-compose.yml` 변경 줄을 `git diff`로 전부 읽었고, 새 값이 `${ENV}` 플레이스홀더이거나 기존 테스트용 값. 실제 자격증명처럼 보이면 스테이징을 멈추고 사용자에게 물음(조용히 되돌리지 않음)
- [BLOCKER] 파일을 이름으로 지정해 스테이징했다
  - 통과: `git add -A`/`.` 없음, `application-test.yaml`·`.env` 미포함
- [BLOCKER] 제목이 `type: 한글 요약` 형식이다
  - 통과: type은 `feat`/`fix`/`docs`/`style`/`refactor`/`test`/`chore` 중 하나, 식별자는 원래 표기 그대로
- [BLOCKER] 본문이 무엇을/어떻게/왜 3항목이다
  - 통과: `- 무엇을:`, `- 어떻게:`, `- 왜:` 세 줄이 모두 있음
- [WARN] 구현 순서대로 단계별 커밋으로 나눴다
  - 통과: 한 커밋이 한 단계(예: 포트 추가 → adapter → 서비스 → 테스트)만 담음
- [WARN] 시스템이 지정한 Co-Authored-By 트레일러가 끝에 있다
- [WARN] amend·force push·`--no-verify`를 쓰지 않았다(명시 요청 제외)
