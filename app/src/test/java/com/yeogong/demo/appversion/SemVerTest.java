package com.yeogong.demo.appversion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SemVer#parse(String)} — task.md "appversion의 version을 semver를 준수해서 로직을
 * 작성한다 ... 단 string값이 아닌 숫자값 기반으로 처리한다".
 */
class SemVerTest {

    @Test
    @DisplayName("MAJOR.MINOR.PATCH 형식을 각 정수로 파싱한다")
    void parse_validFormat_parsesComponents() {
        SemVer version = SemVer.parse("1.2.3");

        assertThat(version.major()).isEqualTo(1);
        assertThat(version.minor()).isEqualTo(2);
        assertThat(version.patch()).isEqualTo(3);
    }

    @Test
    @DisplayName("0.0.0처럼 모든 자리가 0이어도 허용한다")
    void parse_allZeros_ok() {
        SemVer version = SemVer.parse("0.0.0");

        assertThat(version.major()).isZero();
        assertThat(version.minor()).isZero();
        assertThat(version.patch()).isZero();
    }

    @Test
    @DisplayName("자릿수가 다른 버전도 숫자값 기준으로 정확한 컴포넌트를 갖는다 (문자열 비교였다면 어긋났을 사례)")
    void parse_multiDigitComponents_notStringCompared() {
        SemVer version = SemVer.parse("2.10.0");

        assertThat(version.major()).isEqualTo(2);
        assertThat(version.minor()).isEqualTo(10);
        assertThat(version.patch()).isEqualTo(0);
    }

    @Test
    @DisplayName("toString은 다시 MAJOR.MINOR.PATCH 문자열로 되돌린다")
    void toString_roundTrips() {
        assertThat(new SemVer(1, 2, 3).toString()).isEqualTo("1.2.3");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.2", "1.2.3.4", "1.2.a", "v1.2.3", "01.2.3", "1.02.3", "1.2.03", "-1.2.3", ""})
    @DisplayName("semver 핵심 형식(MAJOR.MINOR.PATCH, 앞자리 0 금지)에 맞지 않으면 예외")
    void parse_invalidFormat_throws(String invalid) {
        assertThatThrownBy(() -> SemVer.parse(invalid))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("null이면 예외")
    void parse_null_throws() {
        assertThatThrownBy(() -> SemVer.parse(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("음수 컴포넌트로 직접 생성하면 예외")
    void constructor_negativeComponent_throws() {
        assertThatThrownBy(() -> new SemVer(-1, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
