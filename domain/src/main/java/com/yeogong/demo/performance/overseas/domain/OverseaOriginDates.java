package com.yeogong.demo.performance.overseas.domain;

import com.yeogong.demo.performance.overseas.dto.TicketmasterEventDetail;

/** Ticketmaster 상세 응답에서 메타데이터로 남기는 값과 dateTime 유무다. */
public record OverseaOriginDates(
        boolean hasStartDateTime,
        boolean hasEndDateTime,
        String timezone,
        Boolean spanMultipleDays
) {

    public static OverseaOriginDates from(TicketmasterEventDetail detail) {
        return new OverseaOriginDates(
                detail.getStartDateTime() != null,
                detail.getEndDateTime() != null,
                detail.getTimezone(),
                detail.getSpanMultipleDays());
    }
}
