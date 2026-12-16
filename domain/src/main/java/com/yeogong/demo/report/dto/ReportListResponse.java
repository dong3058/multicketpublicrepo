package com.yeogong.demo.report.dto;

import com.yeogong.demo.report.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

@Getter
@Schema(description = "신고 목록 조회 응답")
public class ReportListResponse {

    @Schema(description = "신고 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<ReportListDto> data;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 1번 — ReportListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 신고처리 상태 필터")
    private final ReportStatus appliedStatus;

    @Schema(description = "적용된 생성일 필터")
    private final LocalDate appliedCreateDate;

    @Schema(description = "적용된 공연 필터")
    private final Long appliedPerformanceId;

    public ReportListResponse(List<ReportListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null, null);
    }

    public ReportListResponse(List<ReportListDto> data, Boolean hasNext,
                               ReportStatus appliedStatus, LocalDate appliedCreateDate,
                               Long appliedPerformanceId) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedStatus = appliedStatus;
        this.appliedCreateDate = appliedCreateDate;
        this.appliedPerformanceId = appliedPerformanceId;
    }
}
