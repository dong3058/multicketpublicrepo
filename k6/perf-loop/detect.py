"""dev에 새로 머지된 PR과 그 배포 상태를 찾는다 — 성능 루프(perf-loop 스킬)의 트리거 단계.

사용: python -I detect.py <state.json 경로>

state.json의 last_merged_pr 이후 dev에 머지된 PR을 오래된 순으로 출력한다. 각 PR에는 제목 접두사와
바뀐 파일로 만든 판단 힌트(hint)를 붙인다 — 최종 판단은 에이전트가 PR 내용을 보고 한다.
  run   : 실행 코드(*/src/main/**)나 실행 설정(docker-compose·Dockerfile·build.gradle)이 바뀜
  skip  : 실행에 영향이 없는 파일만 바뀜(문서·테스트·k6·.claude·.github 등)
  judge : 제목은 chore/docs/test 류인데 실행 코드를 건드림 — 에이전트가 diff를 보고 판단
  skip-payment : 결제·정산(PortOne·KG이니시스) 모듈이 하나라도 끼어 있음 — 루프 대상에서 뺀다(사람이 따로 확인).
                 파일 경로(PAYMENT_FILE)와 diff의 바뀐 줄 키워드(PAYMENT_WORD) 둘 중 하나라도 걸리면 해당.
배포 상태(deploy)는 가장 최근 PR의 머지 커밋에 대한 dev 배포 워크플로 실행 결과다.
"""
import json
import re
import subprocess
import sys

SKIP_TYPES = {"chore", "docs", "test", "ci", "style", "build"}
RUNTIME_FILE = re.compile(r"^(app|domain|infra|common)/src/main/|^docker-compose[^/]*\.ya?ml$|^Dockerfile|(^|/)build\.gradle$")
DEPLOY_WORKFLOW = "deploy.yml"
# 결제·정산 모듈 — 부하 테스트가 PG 호출·실제 금액 처리에 닿을 수 있어 루프에서 제외한다.
PAYMENT_FILE = re.compile(
    r"/demo/(payment|settlement)/"                       # 결제·정산 도메인/인프라/배치 전체
    r"|/demo/member/business/"                          # 사업자 인증 (PortOne 파트너·KG이니시스 예금주 확인)
    r"|/demo/config/payment/"                           # PortOne 클라이언트·서킷 브레이커 설정
    r"|/demo/ticket/service/(TicketPurchaseService|TicketOrderTransactionService|MemberPurchaseLock)\.java$"
    r"|/demo/ticket/controller/TicketController\.java$"  # 예매 → 결제대기 주문 생성
    r"|(?i:portone|inicis)"                             # 파일명에 PortOne·Inicis
    r"|/demo/admin/.*(Settlement|Refund)[^/]*\.java$"   # 관리자 정산·환불
    r"|db/changelog/changes/[^/]*(settlement|payment)[^/]*\.sql$"
)
PAYMENT_WORD = re.compile(r"(?i)portone|inicis|PaymentGateway|SettlementTransfer|PgPayment|PaymentClientService")


def gh(*args):
    out = subprocess.run(["gh", *args], capture_output=True, text=True, encoding="utf-8", check=True).stdout
    return json.loads(out) if out.strip() else None


def payment_hits(number, files):
    """결제·정산 모듈이 끼어 있는 근거(파일 경로·diff 키워드)를 돌려준다. 비어 있으면 해당 없음."""
    hits = [f for f in files if PAYMENT_FILE.search(f)]
    diff = subprocess.run(["gh", "pr", "diff", str(number)], capture_output=True, text=True,
                          encoding="utf-8", errors="replace").stdout
    for line in diff.splitlines():
        if line[:1] in "+-" and not line.startswith(("+++", "---")) and PAYMENT_WORD.search(line):
            hits.append("diff: " + line[:120].strip())
            break
    return hits


def hint(title, files, payment=None):
    m = re.match(r"^(\w+)(\(.+?\))?!?:", title)
    ptype = m.group(1).lower() if m else None
    runtime = [f for f in files if RUNTIME_FILE.search(f)]
    if payment:
        return ptype, "skip-payment", runtime
    if not runtime:
        return ptype, "skip", runtime
    return ptype, ("judge" if ptype in SKIP_TYPES else "run"), runtime


def main():
    sys.stdout.reconfigure(encoding="utf-8")  # Windows 콘솔 기본(cp949)으로 쓰면 한글이 깨진다
    with open(sys.argv[1], encoding="utf-8") as f:
        state = json.load(f)
    last = state.get("last_merged_pr", 0)
    prs = gh("pr", "list", "--base", "dev", "--state", "merged", "--limit", "30",
             "--json", "number,title,mergedAt,mergeCommit,labels")
    new = sorted((p for p in prs if p["number"] > last), key=lambda p: p["mergedAt"])
    result = {"last_merged_pr": last, "new_prs": [], "deploy": None}
    for p in new:
        files = [f["path"] for f in gh("pr", "view", str(p["number"]), "--json", "files")["files"]]
        payment = payment_hits(p["number"], files)
        ptype, h, runtime = hint(p["title"], files, payment)
        result["new_prs"].append({
            "number": p["number"], "title": p["title"], "mergedAt": p["mergedAt"],
            "mergeCommit": (p.get("mergeCommit") or {}).get("oid"), "type": ptype, "hint": h,
            "runtime_files": runtime, "files_count": len(files), "payment_hits": payment,
            "labels": [l["name"] for l in p.get("labels", [])],
        })
    if new:
        sha = result["new_prs"][-1]["mergeCommit"]
        runs = gh("run", "list", "--branch", "dev", "--workflow", DEPLOY_WORKFLOW, "--limit", "10",
                  "--json", "headSha,status,conclusion,createdAt,databaseId") or []
        run = next((r for r in runs if r["headSha"] == sha), None)
        result["deploy"] = run or {"headSha": sha, "status": "not_found"}
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
