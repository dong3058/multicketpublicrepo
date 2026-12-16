package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
@Schema(description = "현금영수증 조회 URL 응답")
public class CashReceiptUrlResponse {

    @Schema(description = "결제 ID (PortOne paymentId)", example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private String paymentId;

    @Schema(description = "현금영수증 조회 URL", example = "https://receipt.example.com/...")
    private String url;
}
