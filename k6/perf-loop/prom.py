"""k6 실행 구간의 Prometheus 지표 최댓값을 읽는다 — 포화 원인(DB 커넥션·톰캣 스레드)을 판정할 때 쓴다.

사용: python -I prom.py <시작 unix초> <끝 unix초> <출력 json> [--url http://localhost:9090]

Prometheus는 dev 서버 안에서만 열려 있어 SSH 터널(localhost:9090)이 필요하다. 연결이 안 되면
{"available": false}만 쓰고 종료 코드 0으로 끝난다 — 지표가 없다고 루프 전체를 실패로 보지 않는다.
"""
import json
import sys
import urllib.parse
import urllib.request

QUERIES = {
    "hikari_active_max": "max(max_over_time(hikaricp_connections_active[{w}s]))",
    "hikari_pending_max": "max(max_over_time(hikaricp_connections_pending[{w}s]))",
    "hikari_max_pool": "max(max_over_time(hikaricp_connections_max[{w}s]))",
    "hikari_acquire_max_s": "max(max_over_time(hikaricp_connections_acquire_seconds_max[{w}s]))",
    "tomcat_busy_max": "max(max_over_time(tomcat_threads_busy_threads[{w}s]))",
    "tomcat_threads_config_max": "max(max_over_time(tomcat_threads_config_max_threads[{w}s]))",
}


def query(url, expr, at):
    q = urllib.parse.urlencode({"query": expr, "time": at})
    with urllib.request.urlopen(f"{url}/api/v1/query?{q}", timeout=5) as r:
        data = json.load(r)
    result = data.get("data", {}).get("result", [])
    return float(result[0]["value"][1]) if result else None


def main():
    sys.stdout.reconfigure(encoding="utf-8")  # Windows 콘솔 기본(cp949)으로 쓰면 한글이 깨진다
    args = sys.argv[1:]
    url = "http://localhost:9090"
    if "--url" in args:
        i = args.index("--url")
        url = args[i + 1]
        args = args[:i] + args[i + 2:]
    start, end, out = int(args[0]), int(args[1]), args[2]
    w = max(end - start, 60)
    try:
        res = {"available": True, "window_s": w}
        for k, expr in QUERIES.items():
            res[k] = query(url, expr.format(w=w), end)
    except Exception as e:  # 터널이 없거나 Prometheus가 내려가 있음
        res = {"available": False, "reason": str(e)}
    with open(out, "w", encoding="utf-8") as f:
        json.dump(res, f, ensure_ascii=False, indent=2)
    print(json.dumps(res, ensure_ascii=False))


if __name__ == "__main__":
    main()
