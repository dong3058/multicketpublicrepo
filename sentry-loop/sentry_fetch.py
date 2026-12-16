"""Sentry 이슈의 최신 이벤트 상세(예외 타입/메시지, 스택트레이스, 태그, 요청 정보)를 받아 JSON으로 저장한다.
sentry-loop 스킬의 분석 단계에서 쓴다 — 웹훅 본문은 신뢰하지 않고 issue_id로 Sentry API를 다시 읽는다.

사용: python -I sentry_fetch.py <issue_id> <output.json>

설정 (SENTRY_LOOP_HOME/.env 또는 환경변수):
  SENTRY_LOOP_API_TOKEN       Sentry Auth Token (issue:read, event:read, project:read 스코프)
  SENTRY_LOOP_ORG_SLUG        조직 슬러그 (현재는 issue 조회에 쓰지 않지만 참고용으로 남김)
  SENTRY_LOOP_SENTRY_BASE_URL 기본 https://sentry.io/api/0 (self-host면 그 주소)
"""
import json
import re
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

HOME = Path(os.environ.get("SENTRY_LOOP_HOME", "C:/Users/dong3/mulTicket-sentry-loop"))


def load_env():
    env_file = HOME / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                v = re.sub(r"\s+#.*$", "", v)  # "값  # 설명" 형태의 줄 끝 인라인 주석 제거
                os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))


def get(url, token):
    req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def extract_exception(event):
    """exception.values 중 마지막(가장 바깥) 예외의 타입/메시지/프레임만 추린다."""
    values = (event.get("exception") or {}).get("values") or []
    if not values:
        return None
    last = values[-1]
    frames = ((last.get("stacktrace") or {}).get("frames") or [])
    # in_app(우리 코드) 프레임만, 최대 15개, 가장 안쪽(에러 발생 지점)이 뒤에 오므로 뒤에서부터 추린다.
    app_frames = [f for f in frames if f.get("in_app")][-15:]
    return {
        "type": last.get("type"),
        "value": last.get("value"),
        "module": last.get("module"),
        "frames": [
            {
                "filename": f.get("filename"),
                "function": f.get("function"),
                "lineno": f.get("lineNo"),
                "context_line": f.get("context"),
            }
            for f in app_frames
        ],
    }


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    load_env()
    if len(sys.argv) != 3:
        sys.exit("사용: python -I sentry_fetch.py <issue_id> <output.json>")
    issue_id, out_path = sys.argv[1], sys.argv[2]

    token = os.environ.get("SENTRY_LOOP_API_TOKEN", "")
    base = os.environ.get("SENTRY_LOOP_SENTRY_BASE_URL", "https://sentry.io/api/0").rstrip("/")
    if not token:
        sys.exit("SENTRY_LOOP_API_TOKEN이 없습니다 — SENTRY_LOOP_HOME/.env에 넣으세요.")

    try:
        issue = get(f"{base}/issues/{issue_id}/", token)
        event = get(f"{base}/issues/{issue_id}/events/latest/", token)
    except (urllib.error.URLError, ValueError) as e:
        sys.exit(f"Sentry API 호출 실패: {e}")

    result = {
        "issue": {
            "id": issue.get("id"),
            "shortId": issue.get("shortId"),
            "title": issue.get("title"),
            "culprit": issue.get("culprit"),
            "permalink": issue.get("permalink"),
            "level": issue.get("level"),
            "status": issue.get("status"),
            "count": issue.get("count"),
            "firstSeen": issue.get("firstSeen"),
            "lastSeen": issue.get("lastSeen"),
            "project": (issue.get("project") or {}).get("slug"),
        },
        "tags": {t.get("key"): t.get("value") for t in (event.get("tags") or [])},
        "exception": extract_exception(event),
        "request": event.get("request") or {},
    }
    Path(out_path).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"저장 완료 → {out_path}")


if __name__ == "__main__":
    main()
