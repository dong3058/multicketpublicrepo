package com.yeogong.demo.performance.festival.dto;

import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "연극제·축제 탭 항목 — performanceCount가 2 이상이면 축제 카드, 1이면 공연 한 건(singlePerformanceId)으로 보여준다")
public record FestivalCardResponse(
        @Schema(description = "축제 묶음 id — 카드 안 공연 목록 조회에 쓴다", example = "15")
        Long groupId,
        @Schema(description = "카드 표시 이름 — 회차가 있으면 회차, 없으면 연도를 붙인다", example = "제16회 서울미래연극제")
        String label,
        @Schema(description = "축제명(그룹 내 가장 긴 축제명)", example = "서울미래연극제")
        String name,
        @Schema(description = "회차(없으면 null)", example = "16", nullable = true)
        Integer roundNo,
        @Schema(description = "축제 연도(공연 시작일 기준)", example = "2026")
        int year,
        @Schema(description = "기간 시작 — 묶음 내 가장 빠른 공연 시작일", example = "2026-11-12")
        LocalDate startDate,
        @Schema(description = "기간 끝 — 묶음 내 가장 늦은 공연 종료일", example = "2026-11-29")
        LocalDate endDate,
        @Schema(description = "대표 포스터 — 종료일이 가장 늦은 공연의 포스터")
        String posterUrl,
        @Schema(description = "묶음 내 공연 수", example = "3")
        int performanceCount,
        @Schema(description = "공연이 1편뿐일 때 그 공연 id(카드 대신 공연으로 보여준다). 2편 이상이면 null", nullable = true)
        Long singlePerformanceId
) {

    public static FestivalCardResponse from(FestivalGroup group) {
        return new FestivalCardResponse(group.getId(), group.label(), group.getName(), group.getRoundNo(),
                group.getFestivalYear(), group.getStartDate().toLocalDate(), group.getEndDate().toLocalDate(),
                group.getPosterUrl(), group.getPerformanceCount(),
                group.getPerformanceCount() == 1 ? group.getRepresentativePerformanceId() : null);
    }
}
