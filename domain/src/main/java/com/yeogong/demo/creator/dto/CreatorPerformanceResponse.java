package com.yeogong.demo.creator.dto;

import com.yeogong.demo.genre.GenreType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@NoArgsConstructor
@Schema(description = "크리에이터 공연 목록 응답")
public class CreatorPerformanceResponse {

    @Schema(description = "공연 목록")
    public List<CreatorPerformanceDto> creatorPerformanceDtoList;

    @Schema(description = "다음 페이지 존재 여부", example = "false")
    public Boolean hasNext;

    // task.md 1번 — getCreatorsPerformances(genre/startDate/endDate)에서만 채워지고,
    // searchByTitle에서는 해당 필터를 받지 않으므로 항상 null이다.
    @Schema(description = "적용된 장르 필터 (내 공연 목록 조회에서만 채워짐)")
    public GenreType appliedGenre;

    @Schema(description = "적용된 공연 시작일 필터 - 이후 (내 공연 목록 조회에서만 채워짐)")
    public LocalDateTime appliedStartDate;

    @Schema(description = "적용된 공연 시작일 필터 - 이전 (내 공연 목록 조회에서만 채워짐)")
    public LocalDateTime appliedEndDate;

    public CreatorPerformanceResponse(List<CreatorPerformanceDto> creatorPerformanceDtoList, Boolean hasNext) {
        this(creatorPerformanceDtoList, hasNext, null, null, null);
    }

    public CreatorPerformanceResponse(List<CreatorPerformanceDto> creatorPerformanceDtoList, Boolean hasNext,
                                       GenreType appliedGenre, LocalDateTime appliedStartDate,
                                       LocalDateTime appliedEndDate) {
        this.creatorPerformanceDtoList = creatorPerformanceDtoList;
        this.hasNext = hasNext;
        this.appliedGenre = appliedGenre;
        this.appliedStartDate = appliedStartDate;
        this.appliedEndDate = appliedEndDate;
    }
}
