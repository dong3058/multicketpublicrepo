package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 관리자 콘솔에서 특정 주문(SUCCESS 상태)을 환불(CANCEL) 처리할 때 쓰는 요청.
 * {@link PaymentCancelRequest}와 달리 paymentId는 요청자가 넘기지 않는다 — orderId가 이미 경로
 * 파라미터로 특정돼 있으므로 서버가 주문에서 직접 조회해 채운다. currentCancelableAmount도 요청자가
 * 넘기지 않는다는 점은 같지만(주문의 paidAmount를 서버가 직접 채운다), {@link PaymentCancelRequest}에도
 * 애초에 그 필드가 없으므로 더는 이 요청만의 차이가 아니다.
 */
@Getter
@NoArgsConstructor
@Schema(description = "관리자 환불(SUCCESS→CANCEL) 처리 요청")
public class AdminOrderRefundRequest {

    @NotNull
    @Schema(description = "환불 금액 — 관람일까지 남은 일수 기준 환불 정책으로 계산된 예상 환불액(원 미만 올림)과 " +
            "일치해야 합니다(일반 회원 취소와 동일한 정책 검증을 거칩니다).")
    private Long amount;

    @Schema(description = "환불 금액 중 세금 공제액. 당분간은 비워두면 됩니다.")
    private Long taxFreeAmount;

    @Schema(description = "환불 금액 중 부가세액. 당분간은 비워두면 됩니다.")
    private Long vatAmount;

    @NotBlank
    @Schema(description = "환불 사유(필수) — PortOne 취소 기록에 남습니다.", example = "고객 요청에 의한 관리자 대행 환불")
    private String reason;

    @Schema(description = "카드사 프로모션 할인 유지 옵션. 당분간은 비워두면 됩니다.")
    private PromotionDiscountRetainOption promotionDiscountRetainOption;

    @Schema(description = "가상계좌 결제건 환불 시 입금 계좌 정보. 가상계좌 결제건이 아니면 비워두면 됩니다.")
    private CancelPaymentBodyRefundAccount cancelPaymentBodyRefundAccount;
}
