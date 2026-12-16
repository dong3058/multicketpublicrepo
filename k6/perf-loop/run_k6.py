"""perf-loop 혼합 부하 테스트 실행기 — 대상 주소·비밀번호를 에이전트에게 보이지 않고 k6에 넘긴다.

사용: python -I k6/perf-loop/run_k6.py <결과 폴더>
  → <결과 폴더>/k6.csv(측정값), <결과 폴더>/k6.log(k6 출력)를 쓰고 k6 종료 코드를 그대로 돌려준다.

에이전트는 권한 허용 목록상 .env를 읽을 수 없다. 이 스크립트가 PERF_LOOP_HOME/.env에서
PERF_LOOP_K6_BASE_URL·PERF_LOOP_K6_PASSWORD(·PERF_LOOP_K6_MAIL)를 읽어 환경변수로만 넘긴다.
조건은 기준선과 같아야 하므로 스크립트(mixed-member-read.js)와 그 기본값은 바꾸지 않는다.
"""
import os
import re
import subprocess
import sys
from pathlib import Path

HOME = Path(os.environ.get("PERF_LOOP_HOME", "C:/Users/dong3/mulTicket-perf-loop"))
SCRIPT = Path(__file__).resolve().parent.parent / "mixed-member-read.js"


def read_env() -> dict:
    values = {}
    env_file = HOME / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                v = re.sub(r"\s+#.*$", "", v)
                values[k.strip()] = v.strip().strip('"').strip("'")
    return values


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) != 2:
        sys.exit("사용: python -I k6/perf-loop/run_k6.py <결과 폴더>")
    out_dir = Path(sys.argv[1])
    out_dir.mkdir(parents=True, exist_ok=True)

    conf = read_env()
    base_url = conf.get("PERF_LOOP_K6_BASE_URL", "")
    password = conf.get("PERF_LOOP_K6_PASSWORD", "")
    if not base_url or not password:
        # 환경 문제 — 스킬은 이 종료 코드를 보고 halted로 처리한다.
        print("PERF_LOOP_K6_BASE_URL 또는 PERF_LOOP_K6_PASSWORD가 비어 있습니다 — 테스트하지 않습니다.")
        sys.exit(3)

    env = {**os.environ, "BASE_URL": base_url, "PASSWORD": password}
    if conf.get("PERF_LOOP_K6_MAIL"):
        env["MAIL"] = conf["PERF_LOOP_K6_MAIL"]

    cmd = ["k6", "run", "-q", "--out", f"csv={out_dir / 'k6.csv'}", str(SCRIPT)]
    with open(out_dir / "k6.log", "w", encoding="utf-8") as log:
        r = subprocess.run(cmd, env=env, stdout=log, stderr=subprocess.STDOUT)
    print(f"k6 종료 code={r.returncode} → {out_dir / 'k6.csv'}, {out_dir / 'k6.log'}")
    sys.exit(r.returncode)


if __name__ == "__main__":
    main()
