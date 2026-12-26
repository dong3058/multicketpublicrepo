package com.yeogong.demo.ticket.dto;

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
    private String ticketType;
    @NotNull
    private Long count;
}
