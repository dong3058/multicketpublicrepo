package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "축제 카드 안 공연 목록 한 페이지")
public record FestivalPerformancePageResponse(
        List<FestivalPerformanceResponse> items,
        @Schema(description = "다음 페이지가 있는지", example = "true")
        boolean hasNext,
        @Schema(description = "다음 요청의 cursorId로 넘길 값(마지막 공연 id). 다음 페이지가 없으면 null", example = "123", nullable = true)
        Long nextCursorId,
        @Schema(description = "다음 요청의 cursorStartAt으로 넘길 값(마지막 공연의 시작 일시). 다음 페이지가 없으면 null",
                example = "2026-11-26T00:00:00", nullable = true)
        LocalDateTime nextCursorStartAt
) {
}
