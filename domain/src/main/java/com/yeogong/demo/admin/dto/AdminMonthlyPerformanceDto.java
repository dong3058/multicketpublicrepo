package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
public class AdminMonthlyPerformanceDto {

    @Schema(description = "공연 ID")
    private final Long performanceId;

    @Schema(description = "공연 제목")
    private final String performanceTitle;

    @Schema(description = "해당 공연 결제 총액")
    private final Long paymentAmount;

    @Schema(description = "해당 공연 취소 총액")
    private final Long cancelAmount;

    public AdminMonthlyPerformanceDto(Long performanceId, String performanceTitle,
                                      Long paymentAmount, Long cancelAmount) {
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.paymentAmount = paymentAmount;
        this.cancelAmount = cancelAmount;
    }
}
