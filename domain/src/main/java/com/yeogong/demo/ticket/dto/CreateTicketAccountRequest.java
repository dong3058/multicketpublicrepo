package com.yeogong.demo.ticket.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
public class CreateTicketAccountRequest {

    private Long performanceId;
    private Long amount;
    private LocalDateTime enableDate;
    private Long price;
    private String seatType;
}
