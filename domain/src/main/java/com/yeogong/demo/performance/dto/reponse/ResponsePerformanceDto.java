package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.PerformanceSort;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "공연 목록 페이지 응답")
public class ResponsePerformanceDto {

    @Schema(description = "공연 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    List<PerformanceListDto> performanceListDtoList;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    Boolean hasNext;

    // task.md 1번 — 필터링이 적용되는 커서 조회는 요청에서 실제로 적용된 필터 값을 응답에도
    // 그대로 되돌려준다. PerformancePageRequest의 선택 필터 각각에 대응하며, 값을 안 보냈으면 null이다.
    @Schema(description = "다음 페이지 요청 시 cursorId로 그대로 전달할 값 — 이번 응답 마지막 항목의 id. " +
            "목록이 비어있으면 null.", example = "42", nullable = true)
    Long cursorId;

    @Schema(description = "다음 페이지 요청 시 cursorStartDate로 그대로 전달할 값 — 이번 응답 마지막 항목의 시작일 " +
            "(sort=IMMINENT에서 사용). 목록이 비어있으면 null.", example = "2025-01-05T19:00:00", nullable = true)
    LocalDateTime cursorStartDate;

    @Schema(description = "다음 페이지 요청 시 cursorPrice로 그대로 전달할 값 — 이번 응답 마지막 항목의 가격 " +
            "(sort=PRICE_ASC에서 사용, 가격 없음은 0). 목록이 비어있으면 null.", example = "15000", nullable = true)
    Long cursorPrice;

    @Schema(description = "적용된 정렬 기준")
    PerformanceSort appliedSort;

    @Schema(description = "적용된 검색 키워드")
    String appliedKeyword;

    @Schema(description = "적용된 장르 필터")
    GenreType appliedGenre;

    @Schema(description = "적용된 지역 필터")
    Region appliedRegion;

    @Schema(description = "적용된 오픈런 여부 필터")
    Boolean appliedIsOpenRun;

    @Schema(description = "적용된 가격 상한 필터")
    Long appliedPrice;

    @Schema(description = "적용된 공연 시작일 필터 (이후)")
    LocalDateTime appliedStartDate;

    @Schema(description = "적용된 공연 시작일 필터 (이전)")
    LocalDateTime appliedEndDate;

    public ResponsePerformanceDto(List<PerformanceListDto> performanceListDtoList, Boolean hasNext) {
        this(performanceListDtoList, hasNext, null, null, null, null, null, null, null);
    }

    /** 커서 값과 적용된 정렬 기준을 응답에 싣는다 — 클라이언트가 이 값들을 다음 요청에 그대로 되돌려 보낸다. */
    public ResponsePerformanceDto withCursor(Long cursorId, LocalDateTime cursorStartDate, Long cursorPrice,
                                             PerformanceSort appliedSort) {
        this.cursorId = cursorId;
        this.cursorStartDate = cursorStartDate;
        this.cursorPrice = cursorPrice;
        this.appliedSort = appliedSort;
        return this;
    }

    public ResponsePerformanceDto(List<PerformanceListDto> performanceListDtoList, Boolean hasNext,
                                   String appliedKeyword, GenreType appliedGenre, Region appliedRegion,
                                   Boolean appliedIsOpenRun, Long appliedPrice,
                                   LocalDateTime appliedStartDate, LocalDateTime appliedEndDate) {
        this.performanceListDtoList = performanceListDtoList;
        this.hasNext = hasNext;
        this.appliedKeyword = appliedKeyword;
        this.appliedGenre = appliedGenre;
        this.appliedRegion = appliedRegion;
        this.appliedIsOpenRun = appliedIsOpenRun;
        this.appliedPrice = appliedPrice;
        this.appliedStartDate = appliedStartDate;
        this.appliedEndDate = appliedEndDate;
    }
}
