package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
public class AdminMonthlyCreatorRevenueDto {

    @Schema(description = "크리에이터 회원 ID")
    private final Long creatorId;

    @Schema(description = "크리에이터 이메일. 탈퇴로 회원 정보가 삭제된 경우 null")
    private final String creatorEmail;

    @Schema(description = "크리에이터 휴대폰 번호. 탈퇴로 회원 정보가 삭제된 경우 null")
    private final String creatorPhone;

    @Schema(description = "크리에이터 닉네임. 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"")
    private final String creatorNickName;

    @Schema(description = "해당 월 전체 결제 총액")
    private final Long totalPaymentAmount;

    @Schema(description = "해당 월 전체 취소 총액")
    private final Long totalCancelAmount;

    @Schema(description = "공연별 결제·취소 내역")
    private final List<AdminMonthlyPerformanceDto> performances;

    public AdminMonthlyCreatorRevenueDto(Long creatorId, String creatorEmail, String creatorPhone,
                                         String creatorNickName, Long totalPaymentAmount,
                                         Long totalCancelAmount,
                                         List<AdminMonthlyPerformanceDto> performances) {
        this.creatorId = creatorId;
        this.creatorEmail = creatorEmail;
        this.creatorPhone = creatorPhone;
        this.creatorNickName = creatorNickName;
        this.totalPaymentAmount = totalPaymentAmount;
        this.totalCancelAmount = totalCancelAmount;
        this.performances = performances;
    }
}
