package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.entity.TicketDate;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class TicketDateDto {

    @Schema(description = "티켓date의 id값", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;
    @Schema(description = "회차가 속한 시즌 ID")
    private Long seasonId;
    @Schema(description = "언제 공연이 있는지에 대한 정보")
    private LocalDateTime enableDate;
    @Schema(description = "티켓수")
    private Long amountLeft;
    @Schema(description = "예매 마감(limitTime)으로 인해 구매 불가 여부. true이면 구매 불가")
    private boolean purchaseDisabled;

    public static TicketDateDto from(TicketDate ticketDate) {
        return TicketDateDto.builder()
                .id(ticketDate.getId())
                .seasonId(ticketDate.getSeason() != null ? ticketDate.getSeason().getId() : null)
                .enableDate(ticketDate.getEnableDate())
                .amountLeft(ticketDate.getAmountLeft())
                .purchaseDisabled(false)
                .build();
    }

    public static TicketDateDto from(TicketDate ticketDate, Integer limitTime) {
        return of(ticketDate.getId(), ticketDate.getSeason() != null ? ticketDate.getSeason().getId() : null,
                ticketDate.getEnableDate(), ticketDate.getAmountLeft(), limitTime);
    }

    public static TicketDateDto from(TicketDateRow row, Integer limitTime) {
        return of(row.id(), row.seasonId(), row.enableDate(), row.amountLeft(), limitTime);
    }

    private static TicketDateDto of(Long id, Long seasonId, LocalDateTime enableDate, Long amountLeft, Integer limitTime) {
        boolean disabled = limitTime != null &&
                !LocalDateTime.now().isBefore(enableDate.minusMinutes(limitTime));
        return TicketDateDto.builder()
                .id(id)
                .seasonId(seasonId)
                .enableDate(enableDate)
                .amountLeft(amountLeft)
                .purchaseDisabled(disabled)
                .build();
    }
}
