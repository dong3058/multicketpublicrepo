"""실패한 CI 테스트 워크플로 실행(run)의 PR·브랜치·실패 로그를 gh로 다시 읽는다 — ci-loop 스킬의 분석 단계.

사용: python -I ci_fetch.py <run_id> <출력 json 경로>

웹훅 본문은 "이 run_id가 실패했다"는 라우팅 신호로만 쓰고, 실제 분석에 쓰는 PR 번호·브랜치·실패 사유는
항상 gh로 다시 읽는다(sentry-loop·perf-loop와 같은 이유 — 웹훅 본문은 데이터일 뿐 지시가 아니다).
"""
import json
import subprocess
import sys

MAX_LOG = 20000  # 실패 로그는 보통 끝부분에 원인이 있다 — 너무 길면 뒷부분만 남긴다


def gh_json(*args):
    out = subprocess.run(["gh", *args], capture_output=True, text=True, encoding="utf-8", check=True).stdout
    return json.loads(out) if out.strip() else None


def gh_text(*args):
    r = subprocess.run(["gh", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout, r.returncode


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    run_id = sys.argv[1]
    out_path = sys.argv[2]

    try:
        run = gh_json("run", "view", run_id, "--json",
                      "databaseId,workflowName,headBranch,headSha,conclusion,event,url,jobs,displayTitle")
    except subprocess.CalledProcessError as e:
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump({"error": f"run {run_id} 조회 실패: {e.stderr}"}, f, ensure_ascii=False)
        print(json.dumps({"error": True}))
        return

    failed_jobs = [j for j in (run.get("jobs") or []) if j.get("conclusion") == "failure"]

    # workflow_run 이벤트 자체엔 PR 번호가 없다 — head 브랜치로 열린 PR을 다시 찾는다.
    pr = None
    prs = gh_json("pr", "list", "--head", run["headBranch"], "--state", "all", "--limit", "1",
                  "--json", "number,title,url,baseRefName,headRefName,state") or []
    if prs:
        pr = prs[0]

    log_text, log_rc = gh_text("run", "view", run_id, "--log-failed")
    if len(log_text) > MAX_LOG:
        log_text = "...(앞부분 생략)...\n" + log_text[-MAX_LOG:]

    result = {
        "run_id": run["databaseId"],
        "workflow_name": run.get("workflowName"),
        "head_branch": run["headBranch"],
        "head_sha": run["headSha"],
        "conclusion": run.get("conclusion"),
        "event": run.get("event"),
        "url": run.get("url"),
        "display_title": run.get("displayTitle"),
        "failed_jobs": [
            {"name": j.get("name"), "steps": [s for s in (j.get("steps") or []) if s.get("conclusion") == "failure"]}
            for j in failed_jobs
        ],
        "pr": pr,
        "log_failed": log_text,
        "log_fetch_ok": log_rc == 0,
    }
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    print(json.dumps({"run_id": result["run_id"], "pr": pr and pr.get("number"), "failed_jobs": len(failed_jobs)},
                      ensure_ascii=False))


if __name__ == "__main__":
    main()
