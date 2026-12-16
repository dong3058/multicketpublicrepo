package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.performance.Performance;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Getter
@Builder
public class TicketAccountResponse {

    private Long performanceId;
    private String performanceTitle;
    private Long amount;
    private Long amountLeft;
    private List<TicketInfoDto> ticketInfos;
    private List<DiscountDto> discounts;
    // amount/ticketInfos/discounts는 선택한 시즌(seasonId 없으면 대표 시즌) 값이고, 전체 시즌(지난 시즌 포함)은 seasons에 담긴다.
    private Long selectedSeasonId;
    private List<SeasonDto> seasons;

    public static TicketAccountResponse of(Performance performance, Long selectedSeasonId, Long amount,
                                           List<TicketInfoDto> ticketInfos,
                                           List<DiscountDto> discounts,
                                           List<SeasonDto> seasons) {
        return TicketAccountResponse.builder()
                .performanceId(performance.getId())
                .performanceTitle(performance.getTitle())
                .selectedSeasonId(selectedSeasonId)
                .amount(amount)
                .ticketInfos(ticketInfos)
                .discounts(discounts)
                .seasons(seasons)
                .build();
    }

    public static TicketAccountResponse of(Long performanceId) {
        return TicketAccountResponse.builder()
                .performanceId(performanceId)
                .build();
    }
}
