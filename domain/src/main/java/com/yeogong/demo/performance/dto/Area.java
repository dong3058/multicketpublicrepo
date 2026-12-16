package com.yeogong.demo.performance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Arrays;

// 대학로는 지역이 아니라 장르(GenreType.DAEHAKRO)로 표시한다. 예전에는 창작자가 대학로 소재 공연장을
// 표시하도록 DAEHAKRO 전용 값을 두었지만, KOPIS 공연은 대학로 여부를 장르(daehakro=Y)로만 주고 지역은
// 서울특별시로 내려줘서 같은 대학로 공연이 지역/장르 두 갈래로 나뉘었다 — 장르 하나로 합치며 이 값을 없앴다.
@Schema(description = "공연 지역 (시/도 단위). 대학로 공연은 지역이 아니라 장르 DAEHAKRO로 표시한다.")
@Slf4j
@Getter
public enum Area {

    //kopis code, 한글명
    SEOUL("11", "서울특별시"),
    INCHEON("28", "인천광역시"),
    DAEJEON("30", "대전광역시"),
    DAEGU("27", "대구광역시"),
    GWANGJU("29", "광주광역시"),
    BUSAN("26", "부산광역시"),
    ULSAN("31", "울산광역시"),
    SEJONG("36", "세종특별자치시"),
    GYEONGGI("41", "경기도"),
    CHUNGBUK("43", "충청북도"),
    CHUNGNAM("44", "충청남도"),
    GYEONGBUK("47", "경상북도"),
    GYEONGNAM("48", "경상남도"),
    JEONBUK("45", "전북특별자치도"),
    JEONNAM("46", "전라남도"),
    // 광주광역시+전라남도 행정통합 후 KOPIS가 내려주는 지역명. 공통코드 문서에서 시도코드를 확인하지
    // 못해 code는 비워 둔다(code는 현재 어디서도 조회에 쓰이지 않고 koreanName으로만 매핑한다).
    JEONNAM_GWANGJU(null, "전남광주통합특별시"),
    GANGWON("51", "강원특별자치도"),
    JEJU("50", "제주특별자치도"),
    ETC("none", "기타");

    private final String code;
    private final String koreanName;

    Area(String code, String koreanName) {
        this.code = code;
        this.koreanName = koreanName;
    }

    /** KOPIS API가 내려주는 한글 지역명(area)을 Area로 변환한다. */
    public static Area fromKoreanName(String koreanName) {
        if (koreanName == null) {
            return Area.ETC;
        }
        return Arrays.stream(Area.values())
                .filter(x -> x.koreanName.equals(koreanName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown area name: " + koreanName));
    }

    // task.md 4번 — KOPIS가 우리가 모르는 지역명을 내려주는 경우 배치 전체를 실패시키지 않고 ETC로
    // 폴백하는 로직이 Performance.resolveArea()/PerformanceJdbcRepository.resolveArea()에 토씨 하나
    // 안 틀리고 중복돼 있었다. fromKoreanName()의 예외 던지는 계약(AreaTest가 검증)은 그대로 두고,
    // "모르면 ETC로 폴백 + 경고 로그"라는 한 가지 정책만 여기로 모았다 — 두 호출부는 이 메서드
    // 호출로 대체된다.
    public static Area resolveFromKoreanName(String koreanName) {
        try {
            return fromKoreanName(koreanName);
        } catch (IllegalArgumentException e) {
            log.warn("Unknown area name from KOPIS: {}", koreanName);
            return ETC;
        }
    }
}
