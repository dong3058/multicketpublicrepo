package com.yeogong.demo.appversion;

import java.util.regex.Pattern;

/**
 * MAJOR.MINOR.PATCH 형태의 semver 버전 값(task.md "appversion의 version을 semver를 준수해서
 * 로직을 작성한다"). 사전/사후 릴리즈 태그(-alpha, +build 등)는 이 앱에서 쓸 일이 없어 지원하지
 * 않는다 — 세 자리 숫자 버전만 다룬다. 문자열이 아니라 각 자리를 정수로 들고 있어야 "숫자값
 * 기반으로 처리한다"는 지시와 자릿수가 다른 버전(예: 2.9.0 vs 2.10.0)의 대소 비교·정렬이
 * 문자열 사전식 비교로 어긋나는 문제를 피할 수 있다.
 *
 * @param major 주 버전
 * @param minor 부 버전
 * @param patch 수 버전
 */
public record SemVer(int major, int minor, int patch) {

    // 실제 semver 스펙과 동일하게 각 자리는 0 또는 0으로 시작하지 않는 자연수만 허용한다(011 같은
    // 값 금지) — 앞자리 0 유무로 같은 값이 다른 문자열로 중복 등록되는 것을 막기 위함이다.
    private static final Pattern SEMVER_CORE = Pattern.compile("^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)$");

    public SemVer {
        if (major < 0 || minor < 0 || patch < 0) {
            throw new IllegalArgumentException("버전 값은 음수일 수 없습니다: " + major + "." + minor + "." + patch);
        }
    }

    /**
     * "MAJOR.MINOR.PATCH" 문자열을 파싱한다. 형식이 semver 핵심 규칙(음수·앞자리 0 불가)에
     * 맞지 않으면 IllegalArgumentException을 던진다.
     */
    public static SemVer parse(String value) {
        if (value == null || !SEMVER_CORE.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "버전은 semver 형식(MAJOR.MINOR.PATCH, 예: 1.2.3)을 따라야 합니다: " + value);
        }
        String[] parts = value.split("\\.");
        return new SemVer(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch;
    }
}
