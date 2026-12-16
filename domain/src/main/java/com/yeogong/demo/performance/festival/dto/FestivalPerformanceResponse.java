package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Schema(description = "축제 카드 안의 공연 한 건")
public record FestivalPerformanceResponse(
        @Schema(description = "공연 id — 공연 상세 조회(GET /api/v1/performances/{id})에 쓴다", example = "123")
        Long performanceId,
        @Schema(description = "공연명", example = "제16회 서울미래연극제, 자소서_찐최종_복구됨")
        String title,
        @Schema(description = "공연장", example = "서울연극창작센터")
        String venueName,
        @Schema(description = "공연 시작일", example = "2026-11-26")
        LocalDate startDate,
        @Schema(description = "공연 종료일", example = "2026-11-29")
        LocalDate endDate,
        @Schema(description = "포스터 이미지 주소")
        String posterUrl,
        @Schema(description = "ONGOING(공연중) / UPCOMING(공연예정)", example = "ONGOING")
        FestivalPerformanceStatus status
) {

    public static FestivalPerformanceResponse of(Long performanceId, String title, String venueName,
                                                 LocalDateTime startDate, LocalDateTime endDate, String posterUrl,
                                                 LocalDate today) {
        LocalDate start = startDate.toLocalDate();
        return new FestivalPerformanceResponse(performanceId, title, venueName, start,
                endDate != null ? endDate.toLocalDate() : null, posterUrl,
                start.isAfter(today) ? FestivalPerformanceStatus.UPCOMING : FestivalPerformanceStatus.ONGOING);
    }
}
