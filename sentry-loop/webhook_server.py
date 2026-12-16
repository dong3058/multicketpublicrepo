"""Sentry 웹훅 수신기 — sentry-loop 스킬 에이전트를 깨운다.

사용: python -I webhook_server.py            (설정은 SENTRY_LOOP_HOME/.env 또는 환경변수)

Sentry-Hook-Resource 헤더로 두 종류를 구분해 받는다(둘 다 같은 Payload URL로 설정해도 됨):
  - event_alert (Alert Rule의 웹훅 액션, action=triggered): 이슈가 재발생할 때마다 매번 오고,
    http.status_code 태그·예외·요청정보가 본문에 이미 다 들어 있어 Sentry API를 또 부를 필요가 없다.
  - issue (Internal Integration의 issue 웹훅, action=created): 이슈가 새로 생길 때 한 번만 오고,
    본문에 태그가 없어 Sentry API로 최신 이벤트를 다시 읽어 http.status_code를 확인해야 한다.
    (perf-loop가 웹훅 본문을 지시로 쓰지 않고 gh로 다시 읽는 것과 같은 이유 — 본문은 데이터일 뿐)

흐름:
  Sentry → 터널(cloudflared/ngrok) → 이 서버 POST /sentry
    → 서명(Sentry-Hook-Signature) 검증까지 동기로 끝내고 바로 200 응답
    → (백그라운드) resource별 필터 통과 시 events/<시각>_<issue_id>.json 저장(필요한 필드만)
    → 작업 스레드가 `claude -p "/sentry-loop ..."`를 한 번에 하나만 실행
       (실행 중에 들어온 이벤트는 모아 두었다가 끝난 뒤 한 번 더 실행 — 겹쳐 돌지 않는다)

에이전트에는 웹훅 페이로드 원문을 넘기지 않고 이벤트 파일 경로만 넘긴다.
"""
import hashlib
import hmac
import json
import re
import os
import shlex
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HOME = Path(os.environ.get("SENTRY_LOOP_HOME", "C:/Users/dong3/mulTicket-sentry-loop"))
MAX_BODY = 2 * 1024 * 1024


def load_env():
    env_file = HOME / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                v = re.sub(r"\s+#.*$", "", v)  # "값  # 설명" 형태의 줄 끝 인라인 주석 제거
                os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))


load_env()
SECRET = os.environ.get("SENTRY_LOOP_WEBHOOK_SECRET", "").encode()
PORT = int(os.environ.get("SENTRY_LOOP_PORT", "8788"))
WEBHOOK_PATH = os.environ.get("SENTRY_LOOP_WEBHOOK_PATH", "/sentry")
REPO_DIR = os.environ.get("SENTRY_LOOP_REPO_DIR", "")
CLAUDE_CMD = os.environ.get("SENTRY_LOOP_CLAUDE_CMD", "claude")
CLAUDE_ARGS = os.environ.get("SENTRY_LOOP_CLAUDE_ARGS", "")
AGENT_TIMEOUT = int(os.environ.get("SENTRY_LOOP_AGENT_TIMEOUT_MIN", "90")) * 60

API_TOKEN = os.environ.get("SENTRY_LOOP_API_TOKEN", "")
ORG_SLUG = os.environ.get("SENTRY_LOOP_ORG_SLUG", "")
BASE_URL = os.environ.get("SENTRY_LOOP_SENTRY_BASE_URL", "https://sentry.io/api/0").rstrip("/")

EVENTS = HOME / "events"
AGENT_LOGS = HOME / "agent-logs"
for d in (EVENTS, AGENT_LOGS):
    d.mkdir(parents=True, exist_ok=True)

_pending = threading.Event()
_lock = threading.Lock()
_seen = set()


def log(msg):
    line = f"{datetime.now():%Y-%m-%d %H:%M:%S} {msg}"
    print(line, flush=True)
    with open(HOME / "webhook.log", "a", encoding="utf-8") as f:
        f.write(line + "\n")


def verify(body, header):
    if not header:
        return False
    expected = hmac.new(SECRET, body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, header)


def fetch_status_code(issue_id):
    """Sentry API로 해당 issue의 최신 이벤트를 읽어 http.status_code 태그 값을 돌려준다.
    실패하면 (None, 사유)."""
    if not API_TOKEN:
        return None, "SENTRY_LOOP_API_TOKEN 미설정"
    url = f"{BASE_URL}/issues/{issue_id}/events/latest/"
    req = urllib.request.Request(url, headers={"Authorization": f"Bearer {API_TOKEN}"})
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, ValueError) as e:
        return None, f"Sentry API 호출 실패: {e}"
    for tag in data.get("tags") or []:
        if tag.get("key") == "http.status_code":
            return tag.get("value"), ""
    return None, "http.status_code 태그 없음"


class Handler(BaseHTTPRequestHandler):
    def _reply(self, code, text):
        self.send_response(code)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.end_headers()
        self.wfile.write(text.encode())

    def do_GET(self):
        if self.path == "/health":
            return self._reply(200, "ok")
        self._reply(404, "not found")

    def do_POST(self):
        if self.path != WEBHOOK_PATH:
            return self._reply(404, "not found")
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_BODY:
            return self._reply(413, "body size")
        body = self.rfile.read(length)
        if not verify(body, self.headers.get("Sentry-Hook-Signature")):
            log("서명 불일치 — 거부")
            return self._reply(401, "bad signature")

        # 서명(보안) 검증까지만 요청 스레드에서 동기로 끝내고 바로 200을 돌려준다 — 나머지(리소스·액션
        # 필터링, Sentry API 재조회, 중복확인, 이벤트 저장)는 응답과 무관하게 백그라운드에서 처리한다.
        # Sentry 웹훅은 응답이 늦으면 타임아웃·재전송으로 처리하는데, fetch_status_code()의 외부 API
        # 호출 지연이 그 타임아웃에 걸리지 않게 하기 위해서다.
        resource = self.headers.get("Sentry-Hook-Resource", "")
        request_id = self.headers.get("Request-ID", "")
        self._reply(200, "accepted")
        threading.Thread(target=self._process, args=(body, resource, request_id), daemon=True).start()

    def _process(self, body, resource, request_id):
        if request_id:
            if request_id in _seen:
                log(f"무시: 중복 request_id={request_id}")
                return
            _seen.add(request_id)

        try:
            p = json.loads(body)
        except ValueError:
            log("JSON 파싱 실패 — 무시")
            return

        if resource == "event_alert":
            self._process_event_alert(p)
            return
        if resource == "issue":
            self._process_issue(p)
            return
        log(f"무시: resource={resource!r}")

    def _process_event_alert(self, p):
        """Alert Rule의 웹훅 액션(resource=event_alert)이 보내는 payload. action=triggered마다 발사되고
        (issue.created와 달리 같은 이슈가 재발생할 때도 매번 온다), 태그·예외·요청정보가 이미 본문에
        다 들어 있어 Sentry API를 또 호출할 필요가 없다."""
        if p.get("action") != "triggered":
            log(f"무시: event_alert action={p.get('action')!r}")
            return
        event = (p.get("data") or {}).get("event") or {}
        issue_id = event.get("issue_id")
        if not issue_id:
            log("무시: event_alert에 issue_id 없음")
            return
        tags = dict(event.get("tags") or [])
        status_code = tags.get("http.status_code")
        if status_code != "500":
            log(f"issue={issue_id} 제외 (http.status_code={status_code!r})")
            return

        web_url = event.get("web_url") or ""
        permalink = web_url.split("/events/")[0] + "/" if "/events/" in web_url else (event.get("issue_url") or "")
        self._save_and_wake(issue_id, {
            "issue_id": issue_id,
            "title": event.get("title"),
            "culprit": event.get("culprit"),
            "permalink": permalink,
            "level": event.get("level"),
            "received_at": datetime.now().isoformat(timespec="seconds"),
        })

    def _process_issue(self, p):
        """Sentry Internal Integration의 issue 웹훅(resource=issue). issue.created는 그 이슈가 새로
        생길 때 단 한 번만 오므로, event_alert가 못 잡는 경우(Alert Rule 설정 전 등)의 보완으로만 쓴다."""
        if p.get("action") != "created":
            log(f"무시: issue action={p.get('action')!r}")
            return
        issue = (p.get("data") or {}).get("issue") or {}
        issue_id = issue.get("id")
        if not issue_id:
            return

        status_code, why = fetch_status_code(issue_id)
        if status_code != "500":
            log(f"issue={issue_id} 제외 ({why or ('status_code=' + str(status_code))})")
            return

        self._save_and_wake(issue_id, {
            "issue_id": issue_id,
            "short_id": issue.get("shortId"),
            "title": issue.get("title"),
            "culprit": issue.get("culprit"),
            "permalink": issue.get("permalink"),
            "project_slug": (issue.get("project") or {}).get("slug"),
            "level": issue.get("level"),
            "received_at": datetime.now().isoformat(timespec="seconds"),
        })

    def _save_and_wake(self, issue_id, summary):
        (EVENTS / f"{datetime.now():%Y%m%d-%H%M%S}_{issue_id}.json").write_text(
            json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
        log(f"500 이슈 수신 issue={issue_id}")
        _pending.set()

    def log_message(self, *args):
        pass


def unprocessed_events():
    return sorted(p for p in EVENTS.glob("*.json"))


def notify(status, subject, body):
    script = Path(__file__).with_name("notify.py")
    try:
        r = subprocess.run([sys.executable, "-I", str(script), "--status", status, "--subject", subject, "--body", body],
                           capture_output=True, text=True, encoding="utf-8", timeout=60)
        log(f"알림 메일: {r.stdout.strip()}")
    except Exception as e:
        log(f"알림 메일 실패: {e}")


def claude_path(p: Path) -> str:
    """권한 규칙용 절대 경로. Claude Code는 Windows 경로를 POSIX 형태(C:\\x → /c/x)로 바꿔 비교하고,
    절대 경로 규칙은 앞에 //를 붙인다."""
    posix = p.resolve().as_posix()
    if re.match(r"^[A-Za-z]:/", posix):
        posix = "/" + posix[0].lower() + posix[2:]
    return "/" + posix


def write_agent_settings() -> Path:
    """에이전트 권한 허용 목록을 HOME/agent-settings.json에 쓴다(경로가 HOME에 따라 달라 실행 때 만든다).

    스킬 절차에 필요한 것만 연다 — 읽기·검색, HOME 안 파일 쓰기(이벤트·state.json·runs·워크트리),
    git 조회·커밋, sentry-fix/* 브랜치 push, PR 생성·조회, 수집·알림 스크립트, Gradle 테스트.
    머지·dev/master push·강제 push·삭제·외부 요청과 .env 읽기는 명시적으로 막는다(deny가 allow보다 우선).
    """
    home = claude_path(HOME)
    settings = {
        "permissions": {
            "defaultMode": "dontAsk",
            "allow": [
                "Read", "Glob", "Grep", "Skill", "Agent", "TodoWrite",
                f"Edit({home}/**)",
                "Bash(git fetch:*)", "Bash(git worktree add:*)", "Bash(git worktree list:*)",
                "Bash(git status:*)", "Bash(git diff:*)", "Bash(git log:*)", "Bash(git show:*)",
                "Bash(git branch:*)", "Bash(git rev-parse:*)", "Bash(git ls-remote:*)", "Bash(git add:*)", "Bash(git commit:*)",
                "Bash(git push -u origin sentry-fix/*)", "Bash(git push origin sentry-fix/*)",
                "Bash(gh pr create:*)", "Bash(gh pr view:*)", "Bash(gh pr list:*)",
                "Bash(python -I sentry-loop/sentry_fetch.py:*)", "Bash(python -I sentry-loop/notify.py:*)",
                "Bash(./gradlew:*)",
                "Bash(cp *application-test.yaml *)",
                "Bash(mkdir:*)", "Bash(ls:*)", "Bash(cd:*)", "Bash(pwd)", "Bash(echo:*)", "Bash(mv:*)",
            ],
            "deny": [
                "Bash(gh pr merge:*)", "Bash(gh api:*)", "Bash(gh repo:*)",
                "Bash(git push * dev*)", "Bash(git push * master*)", "Bash(git push *--force*)",
                "Bash(git push * -f*)", "Bash(git reset --hard*)", "Bash(git clean:*)",
                "Bash(rm:*)", "Bash(curl:*)", "Bash(wget:*)",
                "WebFetch", "WebSearch",
                f"Read({home}/.env)", "Read(**/.env)",
            ],
        }
    }
    path = HOME / "agent-settings.json"
    path.write_text(json.dumps(settings, ensure_ascii=False, indent=2), encoding="utf-8")
    return path


def run_agent():
    events = unprocessed_events()
    if not events:
        return
    ts = f"{datetime.now():%Y%m%d-%H%M%S}"
    prompt = (
        "/sentry-loop 웹훅 트리거 실행. 처리할 이벤트 파일: "
        + ", ".join(str(e) for e in events)
        + " - 스킬의 '웹훅 실행' 절차대로 처리하고, 처리한 이벤트 파일은 events/done으로 옮긴다."
        + f" 루프 폴더(SENTRY_LOOP_HOME)는 {HOME.as_posix()} 이다 — state.json·history.md·runs·events·worktrees는 모두"
        + " 이 폴더 기준이고, 스킬 문서의 기본 경로가 아니다. 파일 쓰기는 이 폴더 안에서만 허용된다."
        + " 권한은 허용 목록으로만 주어진다. Bash 명령은 한 줄에 하나씩, 스킬 문서의 $변수·$(...)·VAR=... 대입은"
        + " 쓰지 말고 위 폴더의 절대 경로를 직접 풀어 적는다(변수가 들어간 명령은 허용 목록과 맞춰 볼 수 없어 거절된다)."
        + " 저장소 스크립트는 저장소 기준 상대 경로(python -I <루프>/<스크립트>.py)로 부르고, 파일 내용은 cat 대신 Read로 읽는다."
    )
    # --add-dir로 SENTRY_LOOP_HOME(이벤트 파일·state.json·수정용 워크트리가 있는 곳)을 열어준다 —
    # 이 디렉터리는 REPO_DIR 밖이라, 안 열어주면 에이전트가 이벤트 파일조차 못 읽는다.
    # 권한은 dontAsk 모드 + 허용 목록 파일로 준다: 목록에 없는 도구·명령은 묻지 않고 거절된다.
    cmd = [CLAUDE_CMD, "-p", prompt, "--add-dir", str(HOME),
           "--permission-mode", "dontAsk", "--settings", str(write_agent_settings()),
           *shlex.split(CLAUDE_ARGS)]
    log(f"에이전트 시작 (이벤트 {len(events)}건) → agent-logs/{ts}.log")
    agent_log = AGENT_LOGS / f"{ts}.log"
    problem = None
    with open(agent_log, "w", encoding="utf-8") as out:
        try:
            r = subprocess.run(cmd, cwd=REPO_DIR or None, stdout=out, stderr=subprocess.STDOUT,
                               timeout=AGENT_TIMEOUT, encoding="utf-8",
                               env={**os.environ, "SENTRY_LOOP_HOME": str(HOME)})
            log(f"에이전트 종료 code={r.returncode}")
            if r.returncode != 0:
                problem = f"에이전트가 비정상 종료했습니다 (code={r.returncode})."
        except subprocess.TimeoutExpired:
            log(f"에이전트 시간 초과({AGENT_TIMEOUT // 60}분) — 강제 종료")
            problem = f"에이전트가 {AGENT_TIMEOUT // 60}분 안에 끝나지 않아 강제 종료했습니다."
    if problem:
        tail = agent_log.read_text(encoding="utf-8", errors="replace")[-3000:]
        body = "\n".join([problem, "이벤트: " + ", ".join(e.name for e in events),
                          f"로그: {agent_log}", "", "--- 로그 마지막 부분 ---", tail])
        notify("오류", "에이전트 실행 실패", body)

    failed = EVENTS / "failed"
    failed.mkdir(exist_ok=True)
    for e in events:
        if e.exists():
            e.rename(failed / e.name)
            log(f"미처리 이벤트 → failed/{e.name}")


def worker():
    if unprocessed_events():
        _pending.set()
    while True:
        _pending.wait()
        time.sleep(5)
        _pending.clear()
        with _lock:
            run_agent()


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    if not SECRET:
        sys.exit("SENTRY_LOOP_WEBHOOK_SECRET이 없습니다 — SENTRY_LOOP_HOME/.env에 넣으세요.")
    if re.search(r"dangerously-skip-permissions|bypassPermissions|--permission-mode", CLAUDE_ARGS):
        sys.exit("SENTRY_LOOP_CLAUDE_ARGS에서 권한 관련 옵션(--dangerously-skip-permissions 등)을 지우세요. "
                 "권한은 수신기가 agent-settings.json 허용 목록으로 준다.")
    if not REPO_DIR or not Path(REPO_DIR).is_dir():
        sys.exit("SENTRY_LOOP_REPO_DIR(에이전트가 작업할 저장소 경로)가 없거나 잘못됐습니다.")
    threading.Thread(target=worker, daemon=True).start()
    log(f"수신 대기 http://127.0.0.1:{PORT}{WEBHOOK_PATH}")
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
