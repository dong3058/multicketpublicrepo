package com.yeogong.demo.performance.overseas.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CountryTagTest {

    @Nested
    @DisplayName("from — CountryCode → CountryTag 변환")
    class From {

        @Test
        @DisplayName("CountryCode.US → CountryTag.US")
        void us_mapsToUs() {
            assertThat(CountryTag.from(CountryCode.US)).isEqualTo(CountryTag.US);
        }

        @Test
        @DisplayName("CountryCode.GB → CountryTag.GB")
        void gb_mapsToGb() {
            assertThat(CountryTag.from(CountryCode.GB)).isEqualTo(CountryTag.GB);
        }

        @Test
        @DisplayName("EU_COUNTRIES 내 국가(DE, IE) → CountryTag.EU")
        void euCountry_mapsToEu() {
            assertThat(CountryTag.from(CountryCode.DE)).isEqualTo(CountryTag.EU);
            assertThat(CountryTag.from(CountryCode.IE)).isEqualTo(CountryTag.EU);
        }

        @Test
        @DisplayName("EU_COUNTRIES에 없는 국가(JP, KR) → CountryTag.ETC")
        void nonTop_mapsToEtc() {
            assertThat(CountryTag.from(CountryCode.JP)).isEqualTo(CountryTag.ETC);
            assertThat(CountryTag.from(CountryCode.KR)).isEqualTo(CountryTag.ETC);
        }

        @Test
        @DisplayName("null → null")
        void null_returnsNull() {
            assertThat(CountryTag.from(null)).isNull();
        }
    }

    @Nested
    @DisplayName("fromJson — JSON 역직렬화")
    class FromJson {

        @Test
        @DisplayName("대문자 \"US\" → CountryTag.US")
        void uppercase_us_fromJson() {
            assertThat(CountryTag.fromJson("US")).isEqualTo(CountryTag.US);
        }

        @Test
        @DisplayName("소문자 \"eu\" → CountryTag.EU")
        void lowercase_eu_fromJson() {
            assertThat(CountryTag.fromJson("eu")).isEqualTo(CountryTag.EU);
        }

        @Test
        @DisplayName("\"GB\" → CountryTag.GB")
        void gb_fromJson() {
            assertThat(CountryTag.fromJson("GB")).isEqualTo(CountryTag.GB);
        }

        @Test
        @DisplayName("\"ETC\" → CountryTag.ETC")
        void etc_fromJson() {
            assertThat(CountryTag.fromJson("ETC")).isEqualTo(CountryTag.ETC);
        }

        @Test
        @DisplayName("null → null")
        void null_returnsNull() {
            assertThat(CountryTag.fromJson(null)).isNull();
        }

        @Test
        @DisplayName("빈 문자열 → null")
        void blank_returnsNull() {
            assertThat(CountryTag.fromJson("")).isNull();
            assertThat(CountryTag.fromJson("   ")).isNull();
        }

        @Test
        @DisplayName("존재하지 않는 값 → null")
        void unknown_returnsNull() {
            assertThat(CountryTag.fromJson("INVALID")).isNull();
            assertThat(CountryTag.fromJson("KR")).isNull();
        }
    }
}
