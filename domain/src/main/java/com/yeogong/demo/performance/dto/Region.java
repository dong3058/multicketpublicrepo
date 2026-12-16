package com.yeogong.demo.performance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

// task.md(추가 지시 1번) — 기존에는 8개 광역권(CAPITAL/CHUNGCHEONG/YEONGNAM/HONAM/GANGWON/JEJU/
// DAEHAKRO/ETC)으로만 필터링할 수 있었는데, 개별 시/도 단위로 필터링해야 하는 요구가 생겨 Region을
// Area와 거의 1:1(광주·전남만 예외 — 아래 참고)로 재구성했다. 이 enum이 목록 조회 필터
// (PerformancePageRequest.region 등)에 그대로 쓰이므로, 값 자체가 바뀌면 기존 필터
// 값(CAPITAL 등)을 쓰던 클라이언트는 더 이상 그 값을 쓸 수 없다 — 079번 changelog가 기존
// performance.region 컬럼 값을 이 새 체계로 백필한다.
@Schema(description = "공연 지역 필터 — Area와 거의 1:1로 대응하는 시/도 단위 값. 예외적으로 " +
        "GWANGJU_JEONNAM만 광주광역시+전라남도 두 Area를 하나로 묶은 값이다(지리적으로 광주가 " +
        "전남에 둘러싸여 있어 두 지역을 분리해 보여줄 실익이 적다는 판단). 대학로 공연만 조회하려면 " +
        "genre=DAEHAKRO를 사용한다(대학로는 지역 값이 아니다).")
@Getter
public enum Region {

    SEOUL,
    INCHEON,
    GYEONGGI,
    DAEJEON,
    SEJONG,
    CHUNGBUK,
    CHUNGNAM,
    DAEGU,
    BUSAN,
    ULSAN,
    GYEONGBUK,
    GYEONGNAM,
    /** 광주광역시 + 전라남도 통합 — Area.GWANGJU/Area.JEONNAM 둘 다 이 값 하나로 매핑된다. */
    GWANGJU_JEONNAM,
    JEONBUK,
    GANGWON,
    JEJU,
    ETC;

    // 창작자가 공연 등록/수정 시 입력하는 값이 Area가 아니라 Region으로 바뀌면서(task.md), Performance
    // 엔티티 내부에는 여전히 Area가 필요해(applyArea가 area/region 둘 다 채움) 역방향 변환이 생겼다.
    // GWANGJU_JEONNAM만 빼면 이름이 그대로라 valueOf로 충분하고, GWANGJU_JEONNAM은 광주/전남 중
    // 어느 쪽인지 알 방법이 없어(Region 선택 시점엔 이미 합쳐진 값) GWANGJU를 대표값으로 고정한다 —
    // 두 지역을 분리해 보여줄 실익이 적다고 이미 판단한 것과 같은 근거(Region 클래스 설명 참고).
    public Area toArea() {
        if (this == GWANGJU_JEONNAM) return Area.GWANGJU;
        return Area.valueOf(this.name());
    }

    public static Region from(Area area) {
        if (area == null) return ETC;
        return switch (area) {
            case SEOUL -> SEOUL;
            case INCHEON -> INCHEON;
            case GYEONGGI -> GYEONGGI;
            case DAEJEON -> DAEJEON;
            case SEJONG -> SEJONG;
            case CHUNGBUK -> CHUNGBUK;
            case CHUNGNAM -> CHUNGNAM;
            case DAEGU -> DAEGU;
            case BUSAN -> BUSAN;
            case ULSAN -> ULSAN;
            case GYEONGBUK -> GYEONGBUK;
            case GYEONGNAM -> GYEONGNAM;
            case GWANGJU, JEONNAM, JEONNAM_GWANGJU -> GWANGJU_JEONNAM;
            case JEONBUK -> JEONBUK;
            case GANGWON -> GANGWON;
            case JEJU -> JEJU;
            case ETC -> ETC;
        };
    }
}
