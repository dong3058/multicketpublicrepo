package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.ticket.TicketType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class TicketInfoRequest {


    @NotNull
    @Schema(description = "티켓 타입")
    private TicketType ticketType;

    @NotNull
    @PositiveOrZero
    @Schema(description = "티켓 타입에 따른 가격")
    private Long price;

    /**
     * 한 공연의 가격은 티켓 타입마다 하나여야 한다 — 예매는 (회차, 타입)으로 가격 한 건을 찾으므로
     * (TicketInfoRepository.findByTicketDateIdAndTicketType) 같은 타입이 두 개면 결과가 2건이라 500이 난다.
     * 공연 등록·수정 진입부에서 호출한다.
     */
    public static void assertNoDuplicateType(List<TicketInfoRequest> ticketInfos) {
        if (ticketInfos == null) return;
        Set<TicketType> seen = new HashSet<>();
        for (TicketInfoRequest info : ticketInfos) {
            if (info.getTicketType() != null && !seen.add(info.getTicketType())) {
                throw new IllegalArgumentException("티켓 타입은 공연당 하나씩만 등록할 수 있습니다. 중복 타입: " + info.getTicketType());
            }
        }
    }
}
