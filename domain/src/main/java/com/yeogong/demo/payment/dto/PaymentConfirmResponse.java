package com.yeogong.demo.payment.dto;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
@Schema(description = "결제 확인 응답")
public class PaymentConfirmResponse {

    @Schema(description = "결제 ID (PortOne paymentId)", example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private String paymentId;

    @Schema(description = "처리 결과 상태 (SUCCESS / FAIL)", example = "SUCCESS")
    private TicketOrderStatus status;

    @Schema(description = "주문 id값", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long orderId;

    // task.md "paidamount,discountamount,orderid를 첨부. discount id는 어차피 스냅샷 형태로 order에
    // 저장중이니 discount id자체는 스킵" — FAIL은 실제로 결제가 완결되지 않았으므로 0으로 내려간다.
    @Schema(description = "할인 적용 후 결제 금액. FAIL 응답은 실제 결제가 이뤄지지 않았으므로 0")
    private Long paidAmount;

    @Schema(description = "할인 금액. FAIL 응답은 실제 결제가 이뤄지지 않았으므로 0")
    private Long discountAmount;
}
