package com.yeogong.demo.performance.overseas.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CountryCodeTest {

    @Nested
    @DisplayName("fromJson — countryName / code 양방향 역직렬화")
    class FromJson {

        @Test
        @DisplayName("countryName으로 정확히 매핑된다")
        void countryName_resolvesToEnum() {
            assertThat(CountryCode.fromJson("United States Of America")).isEqualTo(CountryCode.US);
            assertThat(CountryCode.fromJson("Japan")).isEqualTo(CountryCode.JP);
            assertThat(CountryCode.fromJson("Korea, Republic of")).isEqualTo(CountryCode.KR);
            assertThat(CountryCode.fromJson("China")).isEqualTo(CountryCode.CN);
        }

        @Test
        @DisplayName("대소문자를 구분하지 않고 countryName을 매핑한다")
        void countryName_caseInsensitive() {
            assertThat(CountryCode.fromJson("united states of america")).isEqualTo(CountryCode.US);
            assertThat(CountryCode.fromJson("JAPAN")).isEqualTo(CountryCode.JP);
        }

        @Test
        @DisplayName("코드값(US, JP)도 하위 호환으로 여전히 동작한다")
        void enumCode_stillWorks() {
            assertThat(CountryCode.fromJson("US")).isEqualTo(CountryCode.US);
            assertThat(CountryCode.fromJson("JP")).isEqualTo(CountryCode.JP);
            assertThat(CountryCode.fromJson("kr")).isEqualTo(CountryCode.KR);
        }

        @Test
        @DisplayName("null 또는 빈 문자열은 null을 반환한다")
        void nullOrBlank_returnsNull() {
            assertThat(CountryCode.fromJson(null)).isNull();
            assertThat(CountryCode.fromJson("")).isNull();
            assertThat(CountryCode.fromJson("   ")).isNull();
        }

        @Test
        @DisplayName("존재하지 않는 값은 null을 반환한다")
        void unknown_returnsNull() {
            assertThat(CountryCode.fromJson("없는나라")).isNull();
            assertThat(CountryCode.fromJson("ZZ")).isNull();
        }

        @Test
        @DisplayName("\"etc\" 문자열은 CountryCode.ETC로 역직렬화된다")
        void etc_resolvesToEtcEnum() {
            assertThat(CountryCode.fromJson("etc")).isEqualTo(CountryCode.ETC);
            assertThat(CountryCode.fromJson("ETC")).isEqualTo(CountryCode.ETC);
        }
    }

    @Nested
    @DisplayName("isEtc — ETC 여부 판별")
    class IsEtc {

        @Test
        @DisplayName("ETC는 isEtc()가 true이다")
        void etc_isEtcTrue() {
            assertThat(CountryCode.ETC.isEtc()).isTrue();
        }

        @Test
        @DisplayName("실제 국가 코드는 isEtc()가 false이다")
        void realCountry_isEtcFalse() {
            assertThat(CountryCode.US.isEtc()).isFalse();
            assertThat(CountryCode.JP.isEtc()).isFalse();
            assertThat(CountryCode.KR.isEtc()).isFalse();
        }
    }

    @Nested
    @DisplayName("isEu — EU 가상 코드 여부 판별")
    class IsEu {

        @Test
        @DisplayName("EU는 isEu()가 true이다")
        void eu_isEuTrue() {
            assertThat(CountryCode.EU.isEu()).isTrue();
        }

        @Test
        @DisplayName("실제 국가 코드(US, DE)는 isEu()가 false이다")
        void realCountry_isEuFalse() {
            assertThat(CountryCode.US.isEu()).isFalse();
            assertThat(CountryCode.DE.isEu()).isFalse();
            assertThat(CountryCode.KR.isEu()).isFalse();
        }

        @Test
        @DisplayName("ETC는 isEu()가 false이다")
        void etc_isEuFalse() {
            assertThat(CountryCode.ETC.isEu()).isFalse();
        }
    }

    @Nested
    @DisplayName("EU_COUNTRIES — 유럽 국가 상수 목록")
    class EuCountriesList {

        @Test
        @DisplayName("EU_COUNTRIES에 독일(DE)이 포함된다")
        void eu_countries_contains_DE() {
            assertThat(CountryCode.EU_COUNTRIES).contains(CountryCode.DE);
        }

        @Test
        @DisplayName("EU_COUNTRIES는 비어있지 않다")
        void eu_countries_isNotEmpty() {
            assertThat(CountryCode.EU_COUNTRIES).isNotEmpty();
        }

        @Test
        @DisplayName("EU_COUNTRIES에 가상 코드(EU, ETC)는 포함되지 않는다")
        void eu_countries_doesNotContainVirtualCodes() {
            assertThat(CountryCode.EU_COUNTRIES).doesNotContain(CountryCode.EU, CountryCode.ETC);
        }
    }

    @Nested
    @DisplayName("fromCountryName — 이름 기반 조회")
    class FromCountryName {

        @Test
        @DisplayName("정확한 countryName으로 enum을 반환한다")
        void exactName_returnsEnum() {
            assertThat(CountryCode.fromCountryName("United States Of America")).isEqualTo(CountryCode.US);
            assertThat(CountryCode.fromCountryName("France")).isEqualTo(CountryCode.FR);
        }

        @Test
        @DisplayName("매칭되지 않으면 null을 반환한다")
        void noMatch_returnsNull() {
            assertThat(CountryCode.fromCountryName("Atlantis")).isNull();
        }
    }
}
