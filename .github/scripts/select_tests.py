"""PR에서 바뀐 파일을 보고 돌릴 테스트를 고른다.

사용법: python3 select_tests.py <바뀐 파일 목록 파일>
결과는 GITHUB_OUTPUT(없으면 표준 출력)에 쓴다.
  mode    = all(전체) | selected(골라서) | none(돌릴 테스트 없음)
  filters = selected일 때 Gradle --tests 인자(공백 구분)
  reason  = 고른 이유(요약에 표시)

고르는 규칙
  1. 빌드 설정·공통 모듈·설정 파일이 바뀌면 영향 범위를 알 수 없어 전체를 돌린다.
  2. 바뀐 테스트 클래스는 그대로 돌린다.
  3. 바뀐 자바 파일(프로덕션 코드·테스트 픽스처)의 클래스 이름을 소스에 언급하는 테스트를 돌린다.
     이름 기반이라 리플렉션·빈 주입만으로 엮인 간접 의존은 놓칠 수 있다 — dev 병합 뒤 전체 테스트로 보완한다.
  4. 문서·스크립트 등 코드가 아닌 변경만 있으면 테스트를 돌리지 않는다(컴파일 확인만).
     Liquibase changelog도 여기 속한다 — 테스트 프로파일은 Liquibase를 끄고 Hibernate로 스키마를 만든다.
"""
import os
import re
import sys
from pathlib import Path

TEST_ROOT = Path("app/src/test/java")

# 이 경로가 바뀌면 전체 테스트 — 모든 모듈·테스트 환경에 영향을 준다.
RUN_ALL_PATTERNS = [
    r"(^|/)build\.gradle$",
    r"^settings\.gradle$",
    r"^gradle/",
    r"^gradle\.properties$",
    r"^common/src/main/",          # 예외·응답 형식·AOP 어노테이션 등 전 모듈이 쓰는 공통 코드
    r"/src/main/resources/(?!db/changelog/|templates/)",  # 설정 yaml. 메일 템플릿은 영향 범위가 한정적이라 제외(바뀐 테스트가 있으면 규칙 2로 그대로 돈다)
    r"^\.github/workflows/test\.yml$",
    r"^\.github/scripts/select_tests\.py$",
]

# 비율이 이보다 높으면 고르는 의미가 없어 전체를 돌린다.
RUN_ALL_RATIO = 0.6


def write_output(mode, filters="", reason=""):
    out = os.environ.get("GITHUB_OUTPUT")
    lines = [f"mode={mode}", f"filters={filters}", f"reason={reason}"]
    if out:
        with open(out, "a", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
    else:
        print("\n".join(lines))


def test_class_name(path: Path) -> str:
    return ".".join(path.relative_to(TEST_ROOT).with_suffix("").parts)


def is_test_class(path: Path) -> bool:
    return path.name.endswith("Test.java") or path.name.endswith("Tests.java")


def main():
    changed = [line.strip() for line in Path(sys.argv[1]).read_text(encoding="utf-8").splitlines() if line.strip()]
    if not changed:
        write_output("none", reason="바뀐 파일 없음")
        return

    for f in changed:
        for pattern in RUN_ALL_PATTERNS:
            if re.search(pattern, f):
                write_output("all", reason=f"전체 영향 파일 변경: {f}")
                return

    all_tests = [p for p in TEST_ROOT.rglob("*.java") if is_test_class(p)]
    selected = set()

    changed_java = [Path(f) for f in changed if f.endswith(".java")]

    # 바뀐 테스트 클래스는 그대로 포함(삭제된 파일은 건너뜀)
    for p in changed_java:
        if p.exists() and str(p).startswith(str(TEST_ROOT)) and is_test_class(p):
            selected.add(test_class_name(p))

    # 바뀐 클래스 이름을 언급하는 테스트
    names = {p.stem for p in changed_java if not (str(p).startswith(str(TEST_ROOT)) and is_test_class(p))}
    if names:
        name_re = re.compile(r"\b(" + "|".join(map(re.escape, sorted(names))) + r")\b")
        for t in all_tests:
            if name_re.search(t.read_text(encoding="utf-8", errors="ignore")):
                selected.add(test_class_name(t))

    if not selected:
        write_output("none", reason="관련 테스트 없음(코드 외 변경이거나 참조하는 테스트가 없음)")
        return

    if len(selected) >= len(all_tests) * RUN_ALL_RATIO:
        write_output("all", reason=f"관련 테스트 {len(selected)}/{len(all_tests)}개 — 전체 실행")
        return

    filters = " ".join(f"--tests {name}" for name in sorted(selected))
    write_output("selected", filters, f"관련 테스트 {len(selected)}/{len(all_tests)}개")


if __name__ == "__main__":
    main()
