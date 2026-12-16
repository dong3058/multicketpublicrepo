package com.yeogong.demo.performance.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "회차 후보 한 건 — 클라이언트가 이 중 등록할 enableDate를 골라 기존 등록 API로 보낸다")
public record EnableDatePreviewItem(
        @Schema(description = "공연 일시", example = "2026-10-05T19:30:00")
        LocalDateTime enableDate,
        @Schema(description = "휴일 여부(토·일 또는 법정공휴일)", example = "true")
        boolean isHoliday,
        @Schema(description = "휴일명. 휴일이 아니면 null, 토·일은 \"주말\"", example = "주말")
        String holidayName) {
}
