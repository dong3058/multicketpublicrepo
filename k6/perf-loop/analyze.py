"""k6 CSV 결과를 요약한다 — 성능 루프(perf-loop 스킬)의 검증 단계가 이 출력만 보고 판정한다.

사용: python -I analyze.py <k6 결과 csv> <요약 json 출력 경로> [--baseline <이전 요약 json>]

- 오류율: 커스텀 Rate 지표 errors의 평균(스크립트가 기대 상태 코드가 아니면 1을 넣는다)
- 15초 구간별 처리량·평균 지연, 안정 처리량(평균 지연이 저부하의 2배 이하인 가장 높은 구간),
  포화 처리량(후반부 구간 처리량의 중앙값), 경로별 저부하(첫 60초) 평균
- baseline이 있으면 같은 항목의 변화량을 함께 적는다.
"""
import csv
import json
import statistics
import sys
from collections import defaultdict

BUCKET = 15
SKIP_NAMES = {"setup", "setup_login"}


def summarize(path):
    start = None
    buckets = defaultdict(lambda: [0, 0.0])
    low_load = defaultdict(lambda: [0, 0.0])
    durations = []
    err_sum = err_n = 0
    with open(path, newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            metric, name = row["metric_name"], row["name"]
            if name in SKIP_NAMES:
                continue
            t, v = int(row["timestamp"]), float(row["metric_value"])
            if metric == "errors":
                err_sum += v
                err_n += 1
            elif metric == "http_req_duration":
                if start is None:
                    start = t
                rel = t - start
                b = buckets[rel // BUCKET * BUCKET]
                b[0] += 1
                b[1] += v
                durations.append(v)
                if rel < 60:
                    e = low_load[name]
                    e[0] += 1
                    e[1] += v
    rows = [{"t": k, "rps": round(n / BUCKET, 1), "avg_ms": round(s / n)} for k, (n, s) in sorted(buckets.items())]
    full = rows[:-1] if len(rows) > 1 else rows  # 마지막 구간은 잘려 있을 수 있다
    base_avg = statistics.mean(r["avg_ms"] for r in full[:4]) if full else 0
    stable = max((r["rps"] for r in full if r["avg_ms"] <= base_avg * 2), default=0)
    tail = full[len(full) // 2:]
    durations.sort()
    p95 = durations[int(len(durations) * 0.95)] if durations else 0
    return {
        "requests": len(durations),
        "error_rate": round(err_sum / err_n, 5) if err_n else None,
        "p95_ms": round(p95),
        "low_load_avg_ms": round(base_avg),
        "stable_rps": stable,
        "saturation_rps": round(statistics.median(r["rps"] for r in tail), 1) if tail else 0,
        "endpoints_low_load_ms": {k: round(s / n) for k, (n, s) in sorted(low_load.items())},
        "buckets": rows,
    }


def main():
    sys.stdout.reconfigure(encoding="utf-8")  # Windows 콘솔 기본(cp949)으로 쓰면 한글이 깨진다
    args = sys.argv[1:]
    baseline = None
    if "--baseline" in args:
        i = args.index("--baseline")
        with open(args[i + 1], encoding="utf-8") as f:
            baseline = json.load(f)
        args = args[:i] + args[i + 2:]
    csv_path, out_path = args
    s = summarize(csv_path)
    if baseline:
        s["vs_baseline"] = {
            k: {"before": baseline.get(k), "after": s[k]}
            for k in ("error_rate", "stable_rps", "saturation_rps", "p95_ms", "low_load_avg_ms")
        }
        s["vs_baseline"]["endpoints_low_load_ms"] = {
            k: {"before": baseline.get("endpoints_low_load_ms", {}).get(k), "after": v}
            for k, v in s["endpoints_low_load_ms"].items()
        }
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(s, f, ensure_ascii=False, indent=2)
    print(json.dumps({k: v for k, v in s.items() if k not in ("buckets", "vs_baseline")}, ensure_ascii=False))


if __name__ == "__main__":
    main()
