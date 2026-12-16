package com.yeogong.demo.inquiry.dto;

import com.yeogong.demo.inquiry.InquiryEvent;
import com.yeogong.demo.member.domain.MemberEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "문의 처리 요청")
public class InquiryUpdateRequest {

    @NotNull
    @Schema(description = "적용할 문의 처리 이벤트 (COMPLETE / REJECT). 이미 처리 완료된(COMPLETED/REJECTED) " +
            "문의에 다시 보내면 400으로 거부된다.")
    private InquiryEvent event;

    @NotBlank
    @Schema(description = "관리자 응답 내용 — COMPLETE/REJECT 모든 처리에 필수. 처리한 관리자·응답일자와 " +
            "함께 문의 객체에 기록된다.", example = "확인 결과 승인 처리하였습니다.")
    private String responseContent;

    @Schema(description = "적용할 회원 상태 전이 이벤트 — MEMBER_STATUS 유형을 COMPLETE로 처리할 때만 필수 " +
            "(APPROVE / FREEZE / UNFREEZE / BAN)", example = "APPROVE")
    private MemberEvent memberEvent;

    @Schema(description = "거절 사유 — MEMBER_STATUS 유형을 REJECT로 처리할 때만 필수. 회원 row가 " +
            "삭제되기 전에 이 사유를 담아 신청자에게 안내 메일이 발송된다.", example = "제출하신 서류의 사업자 정보가 확인되지 않습니다.")
    private String rejectReason;
}
