package com.yeogong.demo.report.dto;

import com.yeogong.demo.report.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "신고 목록 조회 요청 (커서 페이지네이션)")
public class ReportListRequest {

    @Min(0)
    @Schema(description = "커서 ID — 직전 응답 마지막 항목 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;

    @Schema(description = "신고처리 상태 필터")
    private ReportStatus status;

    @Schema(description = "생성일 필터 (해당 날짜에 생성된 신고만 조회)", example = "2025-06-18")
    private LocalDate createDate;

    @Schema(description = "특정 공연 필터 — 해당 공연에 대한 신고만 조회", example = "1")
    private Long performanceId;
}
