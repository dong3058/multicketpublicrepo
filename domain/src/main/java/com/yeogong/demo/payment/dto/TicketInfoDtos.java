package com.yeogong.demo.payment.dto;

import com.yeogong.demo.ticket.DiscountType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class TicketInfoDtos {

    @Schema(description = "이 티켓 정보가 속한 주문 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long orderId;
    @Schema(description = "티켓 가격")
    private Long price;
    @Schema(description = "티켓 종류")
    private String ticketType;
    @Schema(description = "구매한 티켓 수량 — 예매 시점 원래 수량(취소·결제 실패 주문도 0이 아니라 원래 매수)")
    private Long count;
    @Schema(description = "이 티켓들에 적용된 할인 종류. 할인 미적용이면 null", nullable = true)
    private DiscountType discountType;
    @Schema(description = "할인 값(PERCENT이면 할인율, FIXED이면 장당 할인 금액). 할인 미적용이면 null", nullable = true)
    private String discountValue;
    @Schema(description = "할인명(주문 시점 이름). 할인 미적용이면 null", nullable = true)
    private String discountName;
    @Schema(description = "이 티켓들(count장)에서 깎인 금액 합계. 할인 미적용이면 0, 기록이 없는 과거 주문은 null", nullable = true)
    private Long discountAmount;

    public TicketInfoDtos(Long orderId,Long price, String ticketType, Long count,
                          DiscountType discountType, String discountValue, String discountName, Long discountAmount) {
        this.orderId = orderId;
        this.price = price;
        this.ticketType = ticketType;
        this.count = count;
        this.discountType = discountType;
        this.discountValue = discountValue;
        this.discountName = discountName;
        this.discountAmount = discountAmount;
    }
}


