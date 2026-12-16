package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class PaymentConfirmRequest {

    /** 티켓 구매 API 응답의 paymentId(= Order.paymentKey) */
    @NotNull
    @Schema(description = "티켓 구매 api로부터 받은 paymentId값")
    private String paymentId;
    /** 결제 요청 금액 (PortOne 검증 시 사용) */
    @NotNull
    @Schema(description = "총 구매 가격")
    private Long amount;
    @NotNull
    @Schema(description = "client에서 결제 처리가되었을 경우 response로 주는payment token값")
    private String paymentToken;
}
