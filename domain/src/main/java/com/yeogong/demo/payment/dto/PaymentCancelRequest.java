package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@Getter
public class PaymentCancelRequest {


    @NotNull
    @Schema(description = "결제 취소할 결제 ID (PortOne paymentId)")
    private String paymentId;
    @Schema(description = "결제 취소금액중 세금 공제액 " +
            "우선 api에서 요구되는지라 넣긴했는대 당분간은 비워두면될거같습니다" )
    private Long taxFreeAmount;
    @Schema(description = "취소 금액중 부가세액 값인대 비워주시면 됩니다")
    private Long vatAmount;
    @NotBlank
    @Schema(description = "취소 사유 필수값")
    private String reason;

    @Schema(description = "카드사 프로모션 할인같은 케이스에 넣는값인대 일단은 비워두시면 될거같습니다")
    private PromotionDiscountRetainOption promotionDiscountRetainOption;

    @Schema(description = "가상 계좌 결제건이 아닌 경우 비우면될거같습니다.-->추후에 결제수단을 뭐로할지에따라 바뀔거같아서" +
            "당분간은 빈값이면될거같습니다")
    private CancelPaymentBodyRefundAccount cancelPaymentBodyRefundAccount;

    /**
     * 취소 금액(amount)·취소 가능 잔액(currentCancelableAmount)은 더 이상 이 요청 바디에 없다.
     * 소비자 직접 취소(POST /order/ticket/cancel)는 GET /order/ticket/{paymentId}/cancel-amount
     * 조회 시점에 캐싱해둔 값을 항상 그대로 쓰므로 클라이언트가 금액을 보낼 필요 자체가 없고(예전엔
     * 필드는 있지만 서버가 값을 무시했다 — 혼란만 컸다), 관리자 환불은 {@link AdminOrderRefundRequest}의
     * amount를 쓴다. PortOne 호출에 실제로 쓰이는 금액은 {@code PaymentClientService#cancelPayment}/
     * {@code #cancelPaymentAsAdmin}의 별도 파라미터로 전달된다.
     */
    @Builder
    public PaymentCancelRequest(String paymentId, Long taxFreeAmount, Long vatAmount,
                                      String reason, PromotionDiscountRetainOption promotionDiscountRetainOption,
                                      CancelPaymentBodyRefundAccount cancelPaymentBodyRefundAccount) {
        this.paymentId = paymentId;
        this.taxFreeAmount = taxFreeAmount;
        this.vatAmount = vatAmount;
        this.reason = reason;
        this.promotionDiscountRetainOption = promotionDiscountRetainOption;
        this.cancelPaymentBodyRefundAccount = cancelPaymentBodyRefundAccount;
    }
}
