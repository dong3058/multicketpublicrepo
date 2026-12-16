package com.yeogong.demo.performance.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RegionTest {

    @Test
    @DisplayName("대부분의 Area는 같은 이름의 Region으로 1:1 매핑된다")
    void from_mostAreas_mapToSameNameRegion() {
        assertThat(Region.from(Area.SEOUL)).isEqualTo(Region.SEOUL);
        assertThat(Region.from(Area.INCHEON)).isEqualTo(Region.INCHEON);
        assertThat(Region.from(Area.GYEONGGI)).isEqualTo(Region.GYEONGGI);
        assertThat(Region.from(Area.DAEJEON)).isEqualTo(Region.DAEJEON);
        assertThat(Region.from(Area.SEJONG)).isEqualTo(Region.SEJONG);
        assertThat(Region.from(Area.CHUNGBUK)).isEqualTo(Region.CHUNGBUK);
        assertThat(Region.from(Area.CHUNGNAM)).isEqualTo(Region.CHUNGNAM);
        assertThat(Region.from(Area.DAEGU)).isEqualTo(Region.DAEGU);
        assertThat(Region.from(Area.BUSAN)).isEqualTo(Region.BUSAN);
        assertThat(Region.from(Area.ULSAN)).isEqualTo(Region.ULSAN);
        assertThat(Region.from(Area.GYEONGBUK)).isEqualTo(Region.GYEONGBUK);
        assertThat(Region.from(Area.GYEONGNAM)).isEqualTo(Region.GYEONGNAM);
        assertThat(Region.from(Area.JEONBUK)).isEqualTo(Region.JEONBUK);
        assertThat(Region.from(Area.GANGWON)).isEqualTo(Region.GANGWON);
        assertThat(Region.from(Area.JEJU)).isEqualTo(Region.JEJU);
        assertThat(Region.from(Area.ETC)).isEqualTo(Region.ETC);
    }

    @Test
    @DisplayName("유일한 예외 — 광주광역시와 전라남도는 둘 다 Region.GWANGJU_JEONNAM 하나로 합쳐진다")
    void from_gwangjuAndJeonnam_mapToMergedRegion() {
        assertThat(Region.from(Area.GWANGJU)).isEqualTo(Region.GWANGJU_JEONNAM);
        assertThat(Region.from(Area.JEONNAM)).isEqualTo(Region.GWANGJU_JEONNAM);
        assertThat(Region.from(Area.JEONNAM_GWANGJU)).isEqualTo(Region.GWANGJU_JEONNAM);
    }

    @Test
    @DisplayName("null 입력 시 Region.ETC를 반환한다")
    void from_null_returns기타() {
        assertThat(Region.from(null)).isEqualTo(Region.ETC);
    }

    @Test
    @DisplayName("모든 Area는 예외 없이 Region으로 매핑된다")
    void from_allAreaValues_resolvableWithoutException() {
        for (Area area : Area.values()) {
            assertThat(Region.from(area)).isNotNull();
        }
    }

    @Test
    @DisplayName("Region 값 개수 — 시/도 16개(광주+전남 통합 반영) + ETC = 17개 (대학로는 장르로 옮겨감)")
    void values_hasExpectedCount() {
        assertThat(Region.values()).hasSize(17);
    }

    // ── toArea() — 등록/수정 요청(Region 입력)을 Performance 내부 저장용 Area로 역변환 ──────

    @Test
    @DisplayName("toArea — GWANGJU_JEONNAM을 제외한 나머지는 이름이 같은 Area로 그대로 매핑된다")
    void toArea_mostRegions_mapToSameNameArea() {
        assertThat(Region.SEOUL.toArea()).isEqualTo(Area.SEOUL);
        assertThat(Region.INCHEON.toArea()).isEqualTo(Area.INCHEON);
        assertThat(Region.GYEONGGI.toArea()).isEqualTo(Area.GYEONGGI);
        assertThat(Region.DAEJEON.toArea()).isEqualTo(Area.DAEJEON);
        assertThat(Region.SEJONG.toArea()).isEqualTo(Area.SEJONG);
        assertThat(Region.CHUNGBUK.toArea()).isEqualTo(Area.CHUNGBUK);
        assertThat(Region.CHUNGNAM.toArea()).isEqualTo(Area.CHUNGNAM);
        assertThat(Region.DAEGU.toArea()).isEqualTo(Area.DAEGU);
        assertThat(Region.BUSAN.toArea()).isEqualTo(Area.BUSAN);
        assertThat(Region.ULSAN.toArea()).isEqualTo(Area.ULSAN);
        assertThat(Region.GYEONGBUK.toArea()).isEqualTo(Area.GYEONGBUK);
        assertThat(Region.GYEONGNAM.toArea()).isEqualTo(Area.GYEONGNAM);
        assertThat(Region.JEONBUK.toArea()).isEqualTo(Area.JEONBUK);
        assertThat(Region.GANGWON.toArea()).isEqualTo(Area.GANGWON);
        assertThat(Region.JEJU.toArea()).isEqualTo(Area.JEJU);
        assertThat(Region.ETC.toArea()).isEqualTo(Area.ETC);
    }

    @Test
    @DisplayName("toArea — GWANGJU_JEONNAM은 광주/전남 중 어느 쪽인지 알 수 없어 GWANGJU를 대표값으로 반환한다")
    void toArea_gwangjuJeonnam_returnsGwangjuAsRepresentative() {
        assertThat(Region.GWANGJU_JEONNAM.toArea()).isEqualTo(Area.GWANGJU);
    }

    @Test
    @DisplayName("toArea — from()의 역변환이다(GWANGJU_JEONNAM 제외 모든 Area에 대해 round-trip 성립)")
    void toArea_isInverseOfFrom_forNonMergedAreas() {
        for (Area area : Area.values()) {
            // 합쳐지는 케이스는 round-trip 불성립(의도됨) — GWANGJU_JEONNAM으로 모였다가 대표값 GWANGJU로만 되돌아간다
            if (area == Area.GWANGJU || area == Area.JEONNAM || area == Area.JEONNAM_GWANGJU) continue;
            assertThat(Region.from(area).toArea()).isEqualTo(area);
        }
    }
}
