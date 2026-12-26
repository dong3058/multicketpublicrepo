package com.yeogong.demo.ticket.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "구매 항목 (v3) — 같은 티켓 종류라도 할인이 다르면 항목을 나눠 보낸다")
public class TicketPurchaseItemV3 {

    @NotBlank
    @Schema(description = "티켓 종류. 공연 상세의 ticketInfos[].ticketType 값 그대로", example = "NORMAL",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String ticketType;

    @NotNull
    @Positive
    @Schema(description = "이 할인으로 구매할 매수", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long count;

    @Schema(description = "이 항목의 티켓 모두에 적용할 할인 ID(공연 상세의 discounts[].id). 할인 미적용이면 null", example = "1",
            nullable = true)
    private Long discountId;
}
