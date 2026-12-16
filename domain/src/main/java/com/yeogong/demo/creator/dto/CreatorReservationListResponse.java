package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "창작자 예매자 리스트 커서 페이지네이션 응답")
public class CreatorReservationListResponse {

    @Schema(description = "예매자 리스트", requiredMode = Schema.RequiredMode.REQUIRED)
    public List<CreatorReservationRowDto> reservations;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    public Boolean hasNext;

    // task.md 1번 — getReservationRows(performanceId, ticketDateId, cursorId, ticketReceived)에서
    // 실제로 적용된 필터를 그대로 되돌려준다. 전체 내역(getAllReservationHistory)은 항상 ticketDateId를
    // null로 넘기므로 appliedTicketDateId도 항상 null이다.
    @Schema(description = "적용된 회차(ticketDateId) 필터 (회차별 간략 리스트에서만 채워짐)")
    public Long appliedTicketDateId;

    @Schema(description = "적용된 티켓 수령 여부 필터")
    public Boolean appliedTicketReceived;

    public CreatorReservationListResponse(List<CreatorReservationRowDto> reservations, Boolean hasNext) {
        this(reservations, hasNext, null, null);
    }

    public CreatorReservationListResponse(List<CreatorReservationRowDto> reservations, Boolean hasNext,
                                           Long appliedTicketDateId, Boolean appliedTicketReceived) {
        this.reservations = reservations;
        this.hasNext = hasNext;
        this.appliedTicketDateId = appliedTicketDateId;
        this.appliedTicketReceived = appliedTicketReceived;
    }
}
