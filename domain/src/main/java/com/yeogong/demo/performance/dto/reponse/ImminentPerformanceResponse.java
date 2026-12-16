package com.yeogong.demo.performance.dto.reponse;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Schema(description = "공연임박 목록 페이지 응답")
public class ImminentPerformanceResponse {

    @Schema(description = "공연 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<PerformanceListDto> performanceListDtoList;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    @Schema(description = "다음 페이지 요청 시 cursorId로 그대로 전달할 값 — 이번 응답 마지막 항목의 id. " +
            "목록이 비어있으면 null.", example = "42", nullable = true)
    private final Long cursorId;

    @Schema(description = "다음 페이지 요청 시 cursorStartDate로 그대로 전달할 값 — 이번 응답 마지막 항목의 " +
            "공연 시작일. 목록이 비어있으면 null.", example = "2025-01-05T19:00:00", nullable = true)
    private final LocalDateTime cursorStartDate;

    public ImminentPerformanceResponse(List<PerformanceListDto> performanceListDtoList, Boolean hasNext,
                                        Long cursorId, LocalDateTime cursorStartDate) {
        this.performanceListDtoList = performanceListDtoList;
        this.hasNext = hasNext;
        this.cursorId = cursorId;
        this.cursorStartDate = cursorStartDate;
    }
}
