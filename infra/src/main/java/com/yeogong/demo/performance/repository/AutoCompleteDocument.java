package com.yeogong.demo.performance.repository;

import com.redis.om.spring.annotations.Document;
import com.redis.om.spring.annotations.Indexed;
import com.redis.om.spring.annotations.Searchable;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import org.springframework.data.annotation.Id;
import lombok.Data;

// 실제 인덱스 스키마는 AutoCompleteIndexSuffixTrieUpgrader.buildSchema()가 WITHSUFFIXTRIE 포함으로 다시 만든다 —
// 필드를 추가/변경하면 그쪽도 같이 고쳐야 한다.
//
// 자동완성 색인(Redis Stack)에 저장되는 문서. 원래 도메인 DTO(AutoCompleteData)에 redis-om 어노테이션을 직접
// 붙여 썼는데, 도메인이 redis-om을 의존하지 않도록 저장용 문서를 infra로 떼어냈다 — 키 접두사·인덱스 이름
// (@Document)과 필드 이름은 그대로라 기존에 저장된 문서와 호환된다. 도메인 쪽 값은 AutoCompleteData가 갖는다.
@Data
@Document(value = "autoCompleteData", indexName = "autoCompleteDataIdx")
public class AutoCompleteDocument {

    /**
     * Redis 문서 키(= @Id) — {@code refId + "_" + performanceType} 형태의 합성 키.
     * 국내 Performance.id와 해외 OverseaPerformance.id는 서로 독립적인 시퀀스라 같은 숫자값이
     * 흔히 발생하는데, 예전에는 원본 id를 그대로 키로 써서 국내/해외 데이터가 서로 덮어쓰는
     * 문제가 있었다. 실제 엔티티 PK는 {@link #refId}에 별도로 보관한다.
     */
    @Id
    private String id;
    /** 응답(표시)용 원문 — 색인하지 않는다. 검색은 {@link #titleNoSpace}/{@link #venueNoSpace}로만 한다. */
    private String title;
    private String venue;
    /**
     * title/venue를 {@link AutoCompleteData#normalizeForSearch}로 정규화한 검색 전용 필드(응답에는 안 내려줌).
     * 구분자·공백을 다 지워서 문서마다 단일 토큰이 되므로, 검색어도 같은 함수로 정규화해 {@code *검색어*}로
     * 찾으면 제목 전체에 대한 부분일치(대소문자 무시)가 된다 — 저장·검색 어느 쪽에 띄어쓰기나 특수문자가
     * 있었든("라이온 킹" ↔ "라이온킹", "Mamma Mia!" ↔ "mamma mia") 매칭된다. 공백 단위 토큰이 없으니
     * 떨어진 단어 조합("mamma musical")이나 순서가 바뀐 검색어는 매칭되지 않는다.
     * 가중치는 공연명 일치를 장소명 일치보다 높게 둔다. 이어 붙인 문자열이라 어간 추출은 의미가 없어 끈다.
     */
    @Searchable(weight = 5.0, nostem = true)
    private String titleNoSpace;
    @Searchable(weight = 0.5, nostem = true)
    private String venueNoSpace;
    /** 국내/해외 구분 플래그 — 국내·해외 자동완성 인덱스를 하나로 통합하면서 추가됨. */
    @Indexed
    private PerformanceType performanceType;
    /** 실제 엔티티 PK (국내: Performance.id, 해외: OverseaPerformance.id) — API 응답의 id로 내려간다. */
    private String refId;

    /** task.md 5-1 — 해외 결과에서 국가 칩을 그리기 위한 필터용 값(US/GB/EU/ETC). 국내는 항상 null. */
    private CountryTag countryTag;

    public static AutoCompleteDocument from(AutoCompleteData data) {
        AutoCompleteDocument doc = new AutoCompleteDocument();
        doc.id = data.getId();
        doc.refId = data.getRefId();
        doc.title = data.getTitle();
        doc.venue = data.getVenue();
        doc.performanceType = data.getPerformanceType();
        doc.countryTag = data.getCountryTag();
        doc.titleNoSpace = data.getTitleNoSpace();
        doc.venueNoSpace = data.getVenueNoSpace();
        return doc;
    }

    public AutoCompleteData toData() {
        return new AutoCompleteData(refId, title, venue, performanceType, countryTag);
    }

    private AutoCompleteDocument() {
    }
}
