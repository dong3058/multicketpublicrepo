package com.yeogong.demo.inquiry.dto;

import com.yeogong.demo.inquiry.InquiryType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "문의 생성 요청")
public class InquiryCreateRequest {

    @NotBlank
    @Schema(description = "문의 제목", example = "환불 문의드립니다")
    private String title;

    @NotBlank
    @Schema(description = "문의 내용")
    private String description;

    @NotNull
    @Schema(description = "문의 타입 (MEMBER_STATUS / PERFORMANCE_CHECK / PERFORMANCE_DUPLICATE / GENERAL)")
    private InquiryType inquiryType;

    @Schema(description = "연관 ID (공연 ID, 주문 ID 등 — GENERAL 이면 null)", example = "42")
    private Long inquiryRefId;
}
