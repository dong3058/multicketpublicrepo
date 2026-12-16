package com.yeogong.demo.performance.overseas.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "해외 공연 키워드 검색 커서 기반 요청")
public class OverseaSearchRequest {

    @Schema(description = "검색 키워드 (공연명 또는 도시명)", example = "Radiohead")
    private String keyword;

    @Schema(description = "커서 ID — 직전 응답 마지막 항목의 id (첫 페이지는 0)", example = "0")
    @Min(0)
    private Long cursorId = 0L;
}
