package com.yeogong.demo.inquiry.dto;

import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.InquiryStatus;
import com.yeogong.demo.inquiry.InquiryType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "문의 목록 항목")
public class InquiryListDto {

    @Schema(description = "문의 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;
    @Schema(description = "작성자 닉네임")
    private final String writerNickName;
    @Schema(description = "제목")
    private final String title;
    @Schema(description = "문의 상태")
    private final InquiryStatus inquiryStatus;
    @Schema(description = "문의 타입")
    private final InquiryType inquiryType;
    @Schema(description = "연관 ID")
    private final Long inquiryRefId;
    @Schema(description = "생성일시")
    private final LocalDateTime createDate;

    private InquiryListDto(Inquiry inquiry) {
        this.id = inquiry.getId();
        this.writerNickName = inquiry.getWriter().getNickName();
        this.title = inquiry.getTitle();
        this.inquiryStatus = inquiry.getInquiryStatus();
        this.inquiryType = inquiry.getInquiryType();
        this.inquiryRefId = inquiry.getInquiryRefId();
        this.createDate = inquiry.getCreateDate();
    }

    public static InquiryListDto from(Inquiry inquiry) {
        return new InquiryListDto(inquiry);
    }
}
