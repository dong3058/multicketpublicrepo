package com.yeogong.demo.payment.dto;

import com.yeogong.demo.ticket.TicketType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class TicketInfoDtos {

    @Schema(description = "이 티켓 정보가 속한 주문 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long orderId;
    @Schema(description = "티켓 가격")
    private Long price;
    @Schema(description = "티켓 종류")
    private TicketType ticketType;
    @Schema(description = "구매한 티켓 수량 — 예매 시점 원래 수량(취소·결제 실패 주문도 0이 아니라 원래 매수)")
    private Long count;

    public TicketInfoDtos(Long orderId,Long price, TicketType ticketType, Long count) {
        this.orderId = orderId;
        this.price = price;
        this.ticketType = ticketType;
        this.count = count;
    }
}


