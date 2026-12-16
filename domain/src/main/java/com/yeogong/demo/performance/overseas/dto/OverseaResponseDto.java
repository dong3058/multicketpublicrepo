package com.yeogong.demo.performance.overseas.dto;

import com.yeogong.demo.performance.overseas.domain.CountryTag;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "해외 공연 목록 페이지 응답")
public class OverseaResponseDto {

    @Schema(description = "해외 공연 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<OverseaPerformanceListDto> performances;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    private Boolean hasNext;

    @Schema(description = "다음 페이지 요청 시 cursorId로 그대로 전달할 값 — 이번 응답 마지막 항목의 id. " +
            "목록이 비어있으면 null.", example = "42", nullable = true)
    private Long cursorId;

    @Schema(description = "다음 페이지 요청 시 cursorStartDate로 그대로 전달할 값 — 이번 응답 마지막 항목의 " +
            "공연 시작일(예매 시작일이 아님). 목록이 비어있거나 마지막 항목의 시작일이 미정이면 null.",
            example = "2025-06-01", nullable = true)
    private LocalDate cursorStartDate;

    // task.md 1번 — OverseaPageRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 검색 키워드")
    private String appliedKeyword;

    @Schema(description = "적용된 국가 태그 필터")
    private CountryTag appliedCountryTag;

    @Schema(description = "적용된 공연 시작일 필터 (이후)")
    private LocalDateTime appliedStartDate;

    @Schema(description = "적용된 공연 시작일 필터 (이전)")
    private LocalDateTime appliedEndDate;

    public OverseaResponseDto(List<OverseaPerformanceListDto> performances, Boolean hasNext) {
        this(performances, hasNext, null, null, null, null);
    }

    public OverseaResponseDto(List<OverseaPerformanceListDto> performances, Boolean hasNext,
                               String appliedKeyword, CountryTag appliedCountryTag,
                               LocalDateTime appliedStartDate, LocalDateTime appliedEndDate) {
        this.performances = performances;
        this.hasNext = hasNext;
        this.appliedKeyword = appliedKeyword;
        this.appliedCountryTag = appliedCountryTag;
        this.appliedStartDate = appliedStartDate;
        this.appliedEndDate = appliedEndDate;
    }

    /** 다음 페이지 요청용 커서(마지막 항목의 id/시작일)를 싣는다 — 클라이언트가 그대로 되돌려 보낸다. */
    public OverseaResponseDto withCursor(Long cursorId, LocalDate cursorStartDate) {
        this.cursorId = cursorId;
        this.cursorStartDate = cursorStartDate;
        return this;
    }
}
