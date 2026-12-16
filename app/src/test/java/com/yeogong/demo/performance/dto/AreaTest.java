package com.yeogong.demo.performance.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AreaTest {

    @Test
    @DisplayName("유효한 한글명으로 조회 시 해당 Area를 반환한다")
    void fromKoreanName_validName_returnsMatchingArea() {
        assertThat(Area.fromKoreanName("서울특별시")).isEqualTo(Area.SEOUL);
        assertThat(Area.fromKoreanName("부산광역시")).isEqualTo(Area.BUSAN);
        assertThat(Area.fromKoreanName("기타")).isEqualTo(Area.ETC);
    }

    @Test
    @DisplayName("null 입력 시 기타를 반환한다")
    void fromKoreanName_null_returns기타() {
        assertThat(Area.fromKoreanName(null)).isEqualTo(Area.ETC);
    }

    @Test
    @DisplayName("존재하지 않는 한글명 입력 시 IllegalArgumentException 발생")
    void fromKoreanName_unknownName_throwsIllegalArgumentException() {
        assertThatThrownBy(() -> Area.fromKoreanName("알수없는지역"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown area name");
    }

    @Test
    @DisplayName("code 값(\"11\" 등)으로 조회 시 IllegalArgumentException 발생 — 한글명 기반 비교임을 검증")
    void fromKoreanName_code_notRecognized() {
        assertThatThrownBy(() -> Area.fromKoreanName("11"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("모든 Area enum을 한글명으로 조회할 수 있다")
    void fromKoreanName_allValues_resolvableByKoreanName() {
        for (Area area : Area.values()) {
            assertThat(Area.fromKoreanName(area.getKoreanName())).isEqualTo(area);
        }
    }

    // task.md 4번 — Performance/PerformanceJdbcRepository에 토씨 하나 안 틀리고 중복돼 있던
    // "모르면 ETC로 폴백" 로직을 resolveFromKoreanName()으로 모았다. fromKoreanName()과 달리
    // 예외를 던지지 않는다.
    @Test
    @DisplayName("resolveFromKoreanName — 유효한 한글명은 fromKoreanName과 동일하게 동작한다")
    void resolveFromKoreanName_validName_returnsMatchingArea() {
        assertThat(Area.resolveFromKoreanName("서울특별시")).isEqualTo(Area.SEOUL);
        // 대학로는 지역이 아니라 장르(GenreType.DAEHAKRO)라 모르는 지역명으로 취급된다.
        assertThat(Area.resolveFromKoreanName("대학로")).isEqualTo(Area.ETC);
        assertThat(Area.resolveFromKoreanName("전남광주통합특별시")).isEqualTo(Area.JEONNAM_GWANGJU);
    }

    @Test
    @DisplayName("resolveFromKoreanName — null 입력 시 기타를 반환한다")
    void resolveFromKoreanName_null_returnsEtc() {
        assertThat(Area.resolveFromKoreanName(null)).isEqualTo(Area.ETC);
    }

    @Test
    @DisplayName("resolveFromKoreanName — 존재하지 않는 한글명은 예외 없이 기타로 폴백한다")
    void resolveFromKoreanName_unknownName_fallsBackToEtcWithoutThrowing() {
        assertThat(Area.resolveFromKoreanName("알수없는지역")).isEqualTo(Area.ETC);
    }
}
