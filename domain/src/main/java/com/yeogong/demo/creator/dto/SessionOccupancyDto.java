package com.yeogong.demo.creator.dto;

import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class SessionOccupancyDto {

    private final Long ticketDateId;
    private final LocalDateTime enableDate;
    private final Long capacity;
    private final Long sold;
    private final double occupancyRate;

    public SessionOccupancyDto(Long ticketDateId, LocalDateTime enableDate, Long capacity, Long sold) {
        this.ticketDateId = ticketDateId;
        this.enableDate = enableDate;
        this.capacity = capacity;
        this.sold = sold;
        this.occupancyRate = (capacity != null && capacity > 0)
                ? (sold != null ? sold : 0L) * 100.0 / capacity : 0.0;
    }
}
