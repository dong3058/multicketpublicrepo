package com.yeogong.demo.alarm.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "알림 이력 커서 페이지네이션 응답")
public record AlarmHistoryCursorResponse(
        @Schema(description = "알림 이력 (최신순)", requiredMode = Schema.RequiredMode.REQUIRED)
        List<AlarmHistoryItemDto> items,
        @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean hasNext
) {
}
