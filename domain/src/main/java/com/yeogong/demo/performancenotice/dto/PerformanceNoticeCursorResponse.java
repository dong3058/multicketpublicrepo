package com.yeogong.demo.performancenotice.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "공연 공지 목록 커서 페이지네이션 응답")
public record PerformanceNoticeCursorResponse(
        @Schema(description = "공지 목록 (최근 등록순)", requiredMode = Schema.RequiredMode.REQUIRED)
        List<PerformanceNoticeItemDto> items,
        @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean hasNext
) {
}
