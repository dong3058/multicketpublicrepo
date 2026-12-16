package com.yeogong.demo.inquiry.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.InquiryStatus;
import com.yeogong.demo.inquiry.InquiryType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "문의 상세 조회 응답")
public class InquiryDetailResponse {

    @Schema(description = "문의 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;
    @Schema(description = "작성자 ID")
    private final Long writerId;
    @Schema(description = "작성자 닉네임")
    private final String writerNickName;
    @Schema(description = "작성자 이메일")
    private final String writerEmail;
    @Schema(description = "제목")
    private final String title;
    @Schema(description = "문의 내용")
    private final String description;
    @Schema(description = "문의 상태")
    private final InquiryStatus inquiryStatus;
    @Schema(description = "문의 타입")
    private final InquiryType inquiryType;
    @Schema(description = "연관 ID")
    private final Long inquiryRefId;
    @Schema(description = "생성일시")
    private final LocalDateTime createDate;
    @Schema(description = "수정일시")
    private final LocalDateTime updateDate;

    @Schema(description = "응답한 관리자 ID. 처리 전에는 null")
    private final Long responderId;
    @Schema(description = "응답한 관리자 닉네임. 처리 전에는 null, 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"")
    private final String responderNickName;
    @Schema(description = "응답 내용. 처리 전에는 null")
    private final String responseContent;
    @Schema(description = "응답 일시. 처리 전에는 null")
    private final LocalDateTime responseDate;

    @Schema(description = "연관 객체 (MEMBER_STATUS → 회원 정보, PERFORMANCE_CHECK → 공연 정보, GENERAL → null)")
    private final Object refDetail;

    private InquiryDetailResponse(Inquiry inquiry, Object refDetail) {
        this.id = inquiry.getId();
        this.writerId = inquiry.getWriter().getId();
        this.writerNickName = inquiry.getWriter().getNickName();
        this.writerEmail = inquiry.getWriter().getEmail();
        this.title = inquiry.getTitle();
        this.description = inquiry.getDescription();
        this.inquiryStatus = inquiry.getInquiryStatus();
        this.inquiryType = inquiry.getInquiryType();
        this.inquiryRefId = inquiry.getInquiryRefId();
        this.createDate = inquiry.getCreateDate();
        this.updateDate = inquiry.getUpdateDate();
        this.responderId = inquiry.getResponder() != null ? inquiry.getResponder().getId() : null;
        this.responderNickName = inquiry.getResponder() != null ? MemberFallback.nickName(inquiry.getResponder()) : null;
        this.responseContent = inquiry.getResponseContent();
        this.responseDate = inquiry.getResponseDate();
        this.refDetail = refDetail;
    }

    public static InquiryDetailResponse from(Inquiry inquiry) {
        return new InquiryDetailResponse(inquiry, null);
    }

    public static InquiryDetailResponse of(Inquiry inquiry, Object refDetail) {
        return new InquiryDetailResponse(inquiry, refDetail);
    }
}
