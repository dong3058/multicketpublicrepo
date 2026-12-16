package com.yeogong.demo.creator.dto;

import lombok.Getter;

import java.time.LocalDate;

@Getter
public class DailyBookingTrendDto {

    private final LocalDate date;
    private final Long count;

    public DailyBookingTrendDto(LocalDate date, Long count) {
        this.date = date;
        this.count = count;
    }
}
