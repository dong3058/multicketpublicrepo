package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
public class ReservationSummaryDto {

    @Schema(description = "주문 상품 (공연명)")
    private final String performanceTitle;

    @Schema(description = "요청한 ticketDateId(회차) 하나에 대한 정산 요약 — 해당 회차에 주문 내역이 없으면 null")
    private final ReservationSessionSummaryDto session;

    private ReservationSummaryDto(String performanceTitle, ReservationSessionSummaryDto session) {
        this.performanceTitle = performanceTitle;
        this.session = session;
    }

    /**
     * aggs는 {@code OrderAdvanceRepositoryImpl.getOrderAggsForSummary}가 단일 ticketDateId로
     * 필터링해 enableDate 하나로만 GROUP BY 한 결과라, 행이 0개(주문 없음) 또는 1개다.
     */
    public static ReservationSummaryDto from(String performanceTitle, List<ReservationOrderAggDto> aggs) {
        ReservationSessionSummaryDto session = aggs.isEmpty()
                ? null
                : ReservationSessionSummaryDto.from(aggs.get(0));

        return new ReservationSummaryDto(performanceTitle, session);
    }
}
