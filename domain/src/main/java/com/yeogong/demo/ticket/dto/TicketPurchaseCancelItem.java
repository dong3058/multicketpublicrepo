package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.TicketType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 부분 취소 요청 단위 — 취소할 티켓 타입 + 수량. */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class TicketPurchaseCancelItem {
    @NotNull
    private TicketType ticketType;
    @NotNull
    private Long count;
}
