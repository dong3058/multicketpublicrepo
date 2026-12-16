package com.yeogong.demo.report.dto;

import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "신고 목록 항목")
public class ReportListDto {

    @Schema(description = "신고 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;
    @Schema(description = "신고당한 공연 ID")
    private final Long performanceId;
    @Schema(description = "신고당한 공연 제목")
    private final String performanceTitle;
    @Schema(description = "신고자 닉네임")
    private final String reporterNickName;
    @Schema(description = "신고처리 상태")
    private final ReportStatus status;
    @Schema(description = "생성일시")
    private final LocalDateTime createDate;

    private ReportListDto(Report report) {
        this.id = report.getId();
        this.performanceId = report.getPerformance().getId();
        this.performanceTitle = report.getPerformance().getTitle();
        this.reporterNickName = report.getReporter().getNickName();
        this.status = report.getStatus();
        this.createDate = report.getCreateDate();
    }

    public static ReportListDto from(Report report) {
        return new ReportListDto(report);
    }
}
