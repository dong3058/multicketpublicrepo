package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class TicketInfoDto {

    @Schema(description = "ticketinfo에 대한 id값", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;
    @Schema(description = "티켓 타입값", example = "NORMAL")
    private TicketType ticketType;
    @Schema(description = "티켓 가격")
    private Long price;

    public static TicketInfoDto from(TicketInfo ticketInfo) {
        return TicketInfoDto.builder()
                .id(ticketInfo.getId())
                .ticketType(ticketInfo.getTicketType())
                .price(ticketInfo.getPrice())
                .build();
    }
}
