package com.yeogong.demo.performance.overseas.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OverseaGroupKeyTest {

    @Test
    @DisplayName("attraction과 venue가 있으면 둘로 묶는다")
    void attractionAndVenue() {
        assertThat(OverseaGroupKey.of("K1", "V1", "Hamilton", "TM-1")).isEqualTo("A:K1|V:V1");
    }

    @Test
    @DisplayName("같은 공연이라도 공연장이 다르면 다른 키다")
    void differentVenue_differentKey() {
        assertThat(OverseaGroupKey.of("K1", "V1", "Hamilton", "TM-1"))
                .isNotEqualTo(OverseaGroupKey.of("K1", "V2", "Hamilton", "TM-2"));
    }

    @Test
    @DisplayName("attraction이 없으면 공연명(대소문자·앞뒤 공백 무시)과 venue로 묶는다")
    void noAttraction_fallsBackToName() {
        assertThat(OverseaGroupKey.of(null, "V1", "  Hamilton ", "TM-1"))
                .isEqualTo(OverseaGroupKey.of(" ", "V1", "HAMILTON", "TM-2"))
                .isEqualTo("N:hamilton|V:V1");
    }

    @Test
    @DisplayName("venue가 없으면 묶지 않고 회차마다 따로 둔다")
    void noVenue_notGrouped() {
        assertThat(OverseaGroupKey.of("K1", null, "Hamilton", "TM-1")).isEqualTo("E:TM-1");
        assertThat(OverseaGroupKey.of(null, null, null, "TM-2")).isEqualTo("E:TM-2");
    }

    @Test
    @DisplayName("키 타입은 키 접두어로 정해진다")
    void keyTypeFromPrefix() {
        assertThat(OverseaGroupKeyType.of(OverseaGroupKey.of("K1", "V1", "Hamilton", "TM-1")))
                .isEqualTo(OverseaGroupKeyType.ATTRACTION_VENUE);
        assertThat(OverseaGroupKeyType.of(OverseaGroupKey.of(null, "V1", "Hamilton", "TM-1")))
                .isEqualTo(OverseaGroupKeyType.NAME_VENUE);
        assertThat(OverseaGroupKeyType.of(OverseaGroupKey.of("K1", null, "Hamilton", "TM-1")))
                .isEqualTo(OverseaGroupKeyType.EVENT);
    }
}
