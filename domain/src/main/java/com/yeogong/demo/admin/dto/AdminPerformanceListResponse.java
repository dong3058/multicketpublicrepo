package com.yeogong.demo.admin.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "관리자 공연 목록 조회 응답")
public class AdminPerformanceListResponse {

    @Schema(description = "공연 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<AdminPerformanceListDto> data;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 1번 — AdminPerformanceListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 장르 필터")
    private final GenreType appliedGenre;

    @Schema(description = "적용된 지역 필터")
    private final Region appliedRegion;

    @Schema(description = "적용된 삭제 여부 필터")
    private final Boolean appliedDeleted;

    @Schema(description = "적용된 크리에이터 회원 ID 필터")
    private final Long appliedMemberId;

    @Schema(description = "적용된 공연 제목 검색 키워드")
    private final String appliedTitle;

    public AdminPerformanceListResponse(List<AdminPerformanceListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null, null, null, null);
    }

    public AdminPerformanceListResponse(List<AdminPerformanceListDto> data, Boolean hasNext,
                                         GenreType appliedGenre, Region appliedRegion, Boolean appliedDeleted,
                                         Long appliedMemberId, String appliedTitle) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedGenre = appliedGenre;
        this.appliedRegion = appliedRegion;
        this.appliedDeleted = appliedDeleted;
        this.appliedMemberId = appliedMemberId;
        this.appliedTitle = appliedTitle;
    }
}
