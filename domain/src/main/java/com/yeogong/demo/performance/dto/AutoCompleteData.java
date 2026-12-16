package com.yeogong.demo.performance.dto;

import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import lombok.Data;

import java.text.Normalizer;
import java.util.regex.Pattern;

// 자동완성 색인에 넣고 꺼내는 값. Redis에 실제로 저장되는 문서는 infra 모듈의 AutoCompleteDocument이고
// (redis-om 어노테이션·인덱스 스키마는 그쪽에 있다), 필드를 추가/변경하면 그 문서와
// AutoCompleteIndexSuffixTrieUpgrader.buildSchema()도 같이 고쳐야 한다.
@Data
public class AutoCompleteData {

    /** RediSearch 기본 TEXT 토크나이저가 단어 구분자로 쓰는 문자(AutoCompleteRedisTokenizationTest가 실측한 목록). */
    private static final Pattern RESERVED_SEPARATORS = Pattern.compile("[,.<>{}\\[\\]\"':;!@#$%^&*()+=~-]");

    /**
     * Redis 문서 키(= @Id) — {@code refId + "_" + performanceType} 형태의 합성 키.
     * 국내 Performance.id와 해외 OverseaPerformance.id는 서로 독립적인 시퀀스라 같은 숫자값이
     * 흔히 발생하는데, 예전에는 원본 id를 그대로 키로 써서 국내/해외 데이터가 서로 덮어쓰는
     * 문제가 있었다. 실제 엔티티 PK는 {@link #refId}에 별도로 보관한다.
     */
    private String id;
    /** 응답(표시)용 원문 — 색인하지 않는다. 검색은 {@link #titleNoSpace}/{@link #venueNoSpace}로만 한다. */
    private String title;
    private String venue;
    /**
     * title/venue를 {@link #normalizeForSearch}로 정규화한 검색 전용 필드(응답에는 안 내려줌).
     * 구분자·공백을 다 지워서 문서마다 단일 토큰이 되므로, 검색어도 같은 함수로 정규화해 {@code *검색어*}로
     * 찾으면 제목 전체에 대한 부분일치(대소문자 무시)가 된다 — 저장·검색 어느 쪽에 띄어쓰기나 특수문자가
     * 있었든("라이온 킹" ↔ "라이온킹", "Mamma Mia!" ↔ "mamma mia") 매칭된다. 공백 단위 토큰이 없으니
     * 떨어진 단어 조합("mamma musical")이나 순서가 바뀐 검색어는 매칭되지 않는다.
     * 가중치는 공연명 일치를 장소명 일치보다 높게 둔다. 이어 붙인 문자열이라 어간 추출은 의미가 없어 끈다.
     */
    private String titleNoSpace;
    private String venueNoSpace;
    /** 국내/해외 구분 플래그 — 국내·해외 자동완성 인덱스를 하나로 통합하면서 추가됨. */
    private PerformanceType performanceType;
    /** 실제 엔티티 PK (국내: Performance.id, 해외: OverseaPerformance.id) — API 응답의 id로 내려간다. */
    private String refId;

    /** task.md 5-1 — 해외 결과에서 국가 칩을 그리기 위한 필터용 값(US/GB/EU/ETC). 국내는 항상 null. */
    private CountryTag countryTag;

    public AutoCompleteData(String refId, String title, String venue, PerformanceType performanceType) {
        this(refId, title, venue, performanceType, null);
    }

    public AutoCompleteData(String refId, String title, String venue, PerformanceType performanceType, CountryTag countryTag) {
        this.id = refId + "_" + performanceType;
        this.refId = refId;
        this.title = title;
        this.venue = venue;
        this.performanceType = performanceType;
        this.countryTag = countryTag;
        this.titleNoSpace = normalizeForSearch(title);
        this.venueNoSpace = normalizeForSearch(venue);
    }

    /** 저장값과 검색어에 똑같이 적용하는 정규화 — NFC 합성 후 토크나이저 구분자와 공백을 전부 지운다.
     *  맥/iOS 입력기는 한글을 NFD(자모 분리)로 보내기도 해서 NFC로 먼저 합친다. */
    public static String normalizeForSearch(String value) {
        if (value == null) {
            return null;
        }
        String nfc = Normalizer.normalize(value, Normalizer.Form.NFC);
        return RESERVED_SEPARATORS.matcher(nfc).replaceAll("").replaceAll("\\s+", "");
    }
}
