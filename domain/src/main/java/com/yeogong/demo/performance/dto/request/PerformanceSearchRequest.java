package com.yeogong.demo.performance.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "공연 키워드 검색 커서 기반 요청")
public class PerformanceSearchRequest {

    @Schema(description = "검색 키워드 (제목 또는 장소명)", example = "레미제라블")
    private String keyword;

    @Schema(description = "커서 ID — 직전 응답 마지막 항목의 id (첫 페이지는 0)", example = "0")
    @Min(0)
    private Long cursorId = 0L;
}
