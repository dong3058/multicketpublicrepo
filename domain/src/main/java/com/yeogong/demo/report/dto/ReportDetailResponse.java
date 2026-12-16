package com.yeogong.demo.report.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.ReportReason;
import com.yeogong.demo.report.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "신고 상세 조회 응답")
public class ReportDetailResponse {

    @Schema(description = "신고 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "신고자 ID")
    private final Long reporterId;
    @Schema(description = "신고자 닉네임")
    private final String reporterNickName;
    @Schema(description = "신고자 이메일")
    private final String reporterEmail;

    @Schema(description = "신고 사유")
    private final ReportReason reason;
    @Schema(description = "신고처리 상태")
    private final ReportStatus status;

    @Schema(description = "신고당한 공연 ID")
    private final Long performanceId;
    @Schema(description = "신고당한 공연 제목")
    private final String performanceTitle;
    @Schema(description = "신고당한 공연 창작자 ID")
    private final Long creatorId;
    @Schema(description = "신고당한 공연 창작자 이름(닉네임). 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"")
    private final String creatorNickName;

    @Schema(description = "처리한 관리자 ID. 처리 전에는 null")
    private final Long handledById;
    @Schema(description = "처리한 관리자 닉네임. 처리 전에는 null, 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"")
    private final String handledByNickName;
    @Schema(description = "처리한 관리자의 소견. 처리 전에는 null")
    private final String opinion;
    @Schema(description = "처리(답변) 일시. 처리 전에는 null")
    private final LocalDateTime handledAt;

    @Schema(description = "생성일시")
    private final LocalDateTime createDate;

    public ReportDetailResponse(Report report) {
        this.id = report.getId();
        this.reporterId = report.getReporter().getId();
        this.reporterNickName = report.getReporter().getNickName();
        this.reporterEmail = report.getReporter().getEmail();
        this.reason = report.getReason();
        this.status = report.getStatus();
        this.performanceId = report.getPerformance().getId();
        this.performanceTitle = report.getPerformance().getTitle();
        this.creatorId = report.getPerformance().getMember() != null ? report.getPerformance().getMember().getId() : null;
        this.creatorNickName = report.getPerformance().getMember() != null ? MemberFallback.nickName(report.getPerformance().getMember()) : null;
        this.handledById = report.getHandledBy() != null ? report.getHandledBy().getId() : null;
        this.handledByNickName = report.getHandledBy() != null ? MemberFallback.nickName(report.getHandledBy()) : null;
        this.opinion = report.getOpinion();
        this.handledAt = report.getHandledAt();
        this.createDate = report.getCreateDate();
    }

    public static ReportDetailResponse from(Report report) {
        return new ReportDetailResponse(report);
    }
}
