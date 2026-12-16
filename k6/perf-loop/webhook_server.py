"""GitHub 웹훅 수신기 — dev 배포 워크플로가 끝나면 성능 루프(perf-loop 스킬) 에이전트를 깨운다.

사용: python -I webhook_server.py            (설정은 PERF_LOOP_HOME/.env 또는 환경변수)

흐름:
  GitHub(workflow_run completed) → 터널(cloudflared/ngrok) → 이 서버 POST /github
    → 서명(X-Hub-Signature-256) 검증 → 대상 이벤트만 걸러 events/<delivery>.json 저장 → 202 응답
    → 작업 스레드가 `claude -p "/perf-loop ..."`를 한 번에 하나만 실행
       (실행 중에 들어온 이벤트는 모아 두었다가 끝난 뒤 한 번 더 실행 — 겹쳐 돌지 않는다)

에이전트에는 페이로드 원문을 넘기지 않고 이벤트 파일 경로만 넘긴다. 에이전트는 PR·배포 정보를 gh로 직접
다시 읽는다(detect.py) — 웹훅 본문의 문자열을 지시로 취급하지 않기 위해서다.
"""
import hashlib
import hmac
import json
import os
import re
import shlex
import subprocess
import sys
import threading
import time
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HOME = Path(os.environ.get("PERF_LOOP_HOME", "C:/Users/dong3/mulTicket-perf-loop"))
MAX_BODY = 5 * 1024 * 1024  # workflow_run 페이로드는 수십 KB


def load_env():
    env_file = HOME / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))


load_env()
SECRET = os.environ.get("PERF_LOOP_WEBHOOK_SECRET", "").encode()
PORT = int(os.environ.get("PERF_LOOP_PORT", "8787"))
REPO = os.environ.get("PERF_LOOP_REPO", "MulTicketOrganization/backendRepository")
WORKFLOW_PATH = os.environ.get("PERF_LOOP_WORKFLOW_PATH", ".github/workflows/deploy.yml")
BRANCH = os.environ.get("PERF_LOOP_BRANCH", "dev")
REPO_DIR = os.environ.get("PERF_LOOP_REPO_DIR", "")
CLAUDE_CMD = os.environ.get("PERF_LOOP_CLAUDE_CMD", "claude")
CLAUDE_ARGS = os.environ.get("PERF_LOOP_CLAUDE_ARGS", "")
AGENT_TIMEOUT = int(os.environ.get("PERF_LOOP_AGENT_TIMEOUT_MIN", "150")) * 60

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
    if not header or not header.startswith("sha256="):
        return False
    expected = "sha256=" + hmac.new(SECRET, body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, header)


def relevant(event, p):
    """dev 배포 워크플로가 끝난 이벤트만 통과시킨다. 그 외에는 (False, 이유)."""
    if event != "workflow_run":
        return False, f"대상 아닌 이벤트 {event}"
    run = p.get("workflow_run") or {}
    if p.get("action") != "completed":
        return False, f"action={p.get('action')}"
    if (p.get("repository") or {}).get("full_name") != REPO:
        return False, "다른 저장소"
    if run.get("path") != WORKFLOW_PATH:
        return False, f"다른 워크플로 {run.get('path')}"
    if run.get("head_branch") != BRANCH:
        return False, f"다른 브랜치 {run.get('head_branch')}"
    return True, ""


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
        if self.path != "/github":
            return self._reply(404, "not found")
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_BODY:
            return self._reply(413, "body size")
        body = self.rfile.read(length)
        if not verify(body, self.headers.get("X-Hub-Signature-256")):
            log("서명 불일치 — 거부")
            return self._reply(401, "bad signature")
        event = self.headers.get("X-GitHub-Event", "")
        delivery = self.headers.get("X-GitHub-Delivery", "")
        if event == "ping":
            log("ping 수신")
            return self._reply(200, "pong")
        if delivery in _seen:
            return self._reply(200, "duplicate")
        try:
            p = json.loads(body)
        except ValueError:
            return self._reply(400, "bad json")
        ok, why = relevant(event, p)
        if not ok:
            return self._reply(200, f"ignored: {why}")
        _seen.add(delivery)
        run = p["workflow_run"]
        # 에이전트에 넘길 최소 정보만 저장한다(원문 페이로드는 저장하지 않음).
        summary = {
            "delivery": delivery,
            "received_at": datetime.now().isoformat(timespec="seconds"),
            "workflow_run_id": run.get("id"),
            "head_sha": run.get("head_sha"),
            "conclusion": run.get("conclusion"),
            "run_started_at": run.get("run_started_at"),
            "html_url": run.get("html_url"),
        }
        (EVENTS / f"{datetime.now():%Y%m%d-%H%M%S}_{delivery}.json").write_text(
            json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
        log(f"배포 완료 이벤트 수신 sha={summary['head_sha']} conclusion={summary['conclusion']}")
        _pending.set()
        self._reply(202, "accepted")

    def log_message(self, *args):  # 기본 접근 로그는 끈다
        pass


def unprocessed_events():
    return sorted(p for p in EVENTS.glob("*.json"))


def notify(status, subject, body):
    """에이전트가 스스로 알리지 못하고 끝난 경우(비정상 종료·시간 초과)에 수신기가 대신 메일을 보낸다."""
    script = Path(__file__).with_name("notify.py")
    try:
        r = subprocess.run([sys.executable, "-I", str(script), "--status", status, "--subject", subject, "--body", body],
                           capture_output=True, text=True, encoding="utf-8", timeout=60)
        log(f"알림 메일: {r.stdout.strip()}")
    except Exception as e:  # 알림 실패가 수신기를 멈추게 하지 않는다
        log(f"알림 메일 실패: {e}")


# 이 루프에만 필요한 명령 — 스킬 문서(perf-loop)의 절차와 함께 고친다.
LOOP_ALLOW = [
    "Bash(python -I k6/perf-loop/detect.py:*)", "Bash(python -I k6/perf-loop/run_k6.py:*)",
    "Bash(python -I k6/perf-loop/analyze.py:*)", "Bash(python -I k6/perf-loop/prom.py:*)",
    "Bash(python -I k6/perf-loop/notify.py:*)",
    "Bash(git checkout -q --detach:*)", "Bash(git push -u origin perf-loop/fix-*)",
    "Bash(gh pr create:*)", "Bash(gh run list:*)", "Bash(gh run view:*)", "Bash(./gradlew:*)", "Bash(rm -rf app/build/test-results/test)",
    "Bash(cp *application-test.yaml *)",
    "Bash(tasklist:*)", "Bash(docker ps:*)",
]


def claude_path(p: Path) -> str:
    """권한 규칙용 절대 경로. Claude Code는 Windows 경로를 POSIX 형태(C:\\x → /c/x)로 바꿔 비교하고,
    절대 경로 규칙은 앞에 //를 붙인다."""
    posix = p.resolve().as_posix()
    if re.match(r"^[A-Za-z]:/", posix):
        posix = "/" + posix[0].lower() + posix[2:]
    return "/" + posix


def write_agent_settings() -> Path:
    """에이전트 권한 허용 목록을 HOME/agent-settings.json에 쓴다(경로가 HOME에 따라 달라 실행 때 만든다).

    스킬 절차에 필요한 것만 연다. 목록에 없는 도구·명령은 dontAsk 모드라 묻지 않고 거절되고,
    deny는 allow보다 우선한다 — 머지·dev/master push·강제 push·외부 요청·.env 읽기는 명시적으로 막는다.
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
                "Bash(gh pr view:*)", "Bash(gh pr list:*)", "Bash(gh pr diff:*)",
                "Bash(mkdir:*)", "Bash(ls:*)", "Bash(cd:*)", "Bash(pwd)", "Bash(echo:*)", "Bash(mv:*)",
                *LOOP_ALLOW,
            ],
            "deny": [
                "Bash(gh pr merge:*)", "Bash(gh api:*)", "Bash(gh repo:*)",
                "Bash(git push * dev*)", "Bash(git push * master*)", "Bash(git push *--force*)",
                "Bash(git push * -f*)", "Bash(git reset --hard*)", "Bash(git clean:*)",
                "Bash(curl:*)", "Bash(wget:*)", "WebFetch", "WebSearch",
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
        "/perf-loop 웹훅 트리거 실행. 처리할 이벤트 파일: "
        + ", ".join(str(e) for e in events)
        + " - 스킬의 '웹훅 실행' 절차대로 처리하고, 처리한 이벤트 파일은 events/done으로 옮긴다."
        + f" 루프 폴더(PERF_LOOP_HOME)는 {HOME.as_posix()} 이다 — state.json·history.md·runs·events·worktrees는 모두"
        + " 이 폴더 기준이고, 스킬 문서의 기본 경로가 아니다. 파일 쓰기는 이 폴더 안에서만 허용된다."
        + " 권한은 허용 목록으로만 주어진다. Bash 명령은 한 줄에 하나씩, 스킬 문서의 $변수·$(...)·VAR=... 대입은"
        + " 쓰지 말고 위 폴더의 절대 경로를 직접 풀어 적는다(변수가 들어간 명령은 허용 목록과 맞춰 볼 수 없어 거절된다)."
        + " 저장소 스크립트는 저장소 기준 상대 경로(python -I <루프>/<스크립트>.py)로 부르고, 파일 내용은 cat 대신 Read로 읽는다."
    )
    # --add-dir로 HOME(이벤트 파일·state.json·runs·수정용 워크트리가 있는 곳)을 열어준다 — REPO_DIR 밖이다.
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
                               env={**os.environ, "PERF_LOOP_HOME": str(HOME)})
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

    # 에이전트가 옮기지 못한 이벤트는 다음 실행에 다시 넘기지 않도록 failed로 옮긴다(무한 반복 방지).
    failed = EVENTS / "failed"
    failed.mkdir(exist_ok=True)
    for e in events:
        if e.exists():
            e.rename(failed / e.name)
            log(f"미처리 이벤트 → failed/{e.name}")


def worker():
    if unprocessed_events():  # 서버가 꺼져 있던 동안 남은 이벤트
        _pending.set()
    while True:
        _pending.wait()
        time.sleep(5)  # 몰려 오는 이벤트를 한 번에 묶는다
        _pending.clear()
        with _lock:
            run_agent()


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    if not SECRET:
        sys.exit("PERF_LOOP_WEBHOOK_SECRET이 없습니다 — PERF_LOOP_HOME/.env에 넣으세요.")
    if re.search(r"dangerously-skip-permissions|bypassPermissions|--permission-mode", CLAUDE_ARGS):
        sys.exit("PERF_LOOP_CLAUDE_ARGS에서 권한 관련 옵션(--dangerously-skip-permissions 등)을 지우세요. "
                 "권한은 수신기가 agent-settings.json 허용 목록으로 준다.")
    if not REPO_DIR or not Path(REPO_DIR).is_dir():
        sys.exit("PERF_LOOP_REPO_DIR(에이전트가 작업할 저장소 경로)가 없거나 잘못됐습니다.")
    threading.Thread(target=worker, daemon=True).start()
    log(f"수신 대기 http://127.0.0.1:{PORT}/github (repo={REPO}, workflow={WORKFLOW_PATH}, branch={BRANCH})")
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
