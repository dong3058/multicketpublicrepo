package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "공연 제목 자동완성 항목 (국내/해외 통합)")
public class AutoCompleteResponse {

    @Schema(description = "공연 제목", example = "레미제라블")
    private String title;

    @Schema(description = "장소명")
    private String venue;

    @Schema(description = "공연 ID (국내 Performance.id 또는 해외 OverseaPerformance.id)", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private String id;

    @Schema(description = "대상 종류 — 국내/해외 구분 플래그", example = "PERFORMANCE")
    private PerformanceType performanceType;

    // task.md 5-1 — countryTag는 쿼리 파라미터로는 이미 받고 있는데 자동완성 응답에는 빠져있었다.
    // 국내 항목은 항상 null.
    @Schema(description = "국가 태그 (해외만; 국내는 null)", example = "GB")
    private CountryTag countryTag;

    public AutoCompleteResponse(String title, String venue, String id, PerformanceType performanceType) {
        this(title, venue, id, performanceType, null);
    }

    public AutoCompleteResponse(String title, String venue, String id, PerformanceType performanceType, CountryTag countryTag) {
        this.title = title;
        this.venue = venue;
        this.id = id;
        this.performanceType = performanceType;
        this.countryTag = countryTag;
    }
}
