package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.TicketType;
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
    private TicketType seatType;
}
