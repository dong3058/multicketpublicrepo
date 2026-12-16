package com.yeogong.demo.performance.festival.dto;

import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "관리자용 축제 카드 — 숨긴 카드도 포함한다")
public record FestivalAdminCardResponse(
        @Schema(description = "축제 카드 id — 숨기기·합치기에 쓴다", example = "15")
        Long groupId,
        @Schema(description = "묶음 키 — 공백 제거·소문자 축제명_연도. 축제명을 못 뽑은 공연은 P:공연id", example = "서울미래연극제_2026")
        String groupKey,
        @Schema(description = "카드 표시 이름 — 회차가 있으면 회차, 없으면 연도를 붙인다", example = "제16회 서울미래연극제")
        String label,
        @Schema(description = "기간 시작 — 묶음 내 가장 빠른 공연 시작일", example = "2026-11-12")
        LocalDate startDate,
        @Schema(description = "기간 끝 — 묶음 내 가장 늦은 공연 종료일", example = "2026-11-29")
        LocalDate endDate,
        @Schema(description = "대표 포스터 — 종료일이 가장 늦은 공연의 포스터")
        String posterUrl,
        @Schema(description = "묶음 내 공연 수", example = "3")
        int performanceCount,
        @Schema(description = "숨김 여부", example = "false")
        boolean hidden
) {

    public static FestivalAdminCardResponse from(FestivalGroup group) {
        return new FestivalAdminCardResponse(group.getId(), group.getGroupKey(), group.label(),
                group.getStartDate() != null ? group.getStartDate().toLocalDate() : null,
                group.getEndDate() != null ? group.getEndDate().toLocalDate() : null,
                group.getPosterUrl(), group.getPerformanceCount(), group.isHidden());
    }
}
