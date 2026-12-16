package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
public class DdayBookingCountDto {

    @Schema(description = "공연일까지 남은 일수 (0=당일, 1=하루 전, 30=30일 전)")
    private final Integer dday;

    @Schema(description = "해당 D-Day에 결제된 예매 건수")
    private final Long count;

    public DdayBookingCountDto(Integer dday, Long count) {
        this.dday = dday;
        this.count = count;
    }
}
