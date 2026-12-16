package com.yeogong.demo.inquiry.dto;

import com.yeogong.demo.inquiry.InquiryStatus;
import com.yeogong.demo.inquiry.InquiryType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

@Getter
@Schema(description = "문의 목록 조회 응답")
public class InquiryListResponse {

    @Schema(description = "문의 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<InquiryListDto> data;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 1번 — InquiryListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 문의 타입 필터")
    private final InquiryType appliedInquiryType;

    @Schema(description = "적용된 문의 상태 필터")
    private final InquiryStatus appliedInquiryStatus;

    @Schema(description = "적용된 생성일 필터")
    private final LocalDate appliedCreateDate;

    public InquiryListResponse(List<InquiryListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null, null);
    }

    public InquiryListResponse(List<InquiryListDto> data, Boolean hasNext,
                                InquiryType appliedInquiryType, InquiryStatus appliedInquiryStatus,
                                LocalDate appliedCreateDate) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedInquiryType = appliedInquiryType;
        this.appliedInquiryStatus = appliedInquiryStatus;
        this.appliedCreateDate = appliedCreateDate;
    }
}
