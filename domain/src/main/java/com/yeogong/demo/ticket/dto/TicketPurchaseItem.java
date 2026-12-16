package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.TicketType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 예매 요청 단위 — 티켓 타입 + 수량. */
@Getter
@NoArgsConstructor
public class TicketPurchaseItem {

    @NotNull
    @Schema(description = "선택한 ticketType값")
    private TicketType ticketType;
    @Schema(description = "선택한 티켓타입ㅂ의 가격")
    @NotNull
    private Long count;
}
