package com.yeogong.demo.payment.dto;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
@Schema(description = "결제 취소 응답")
public class PaymentCancelResponse {

    @Schema(description = "결제 ID (PortOne paymentId)", example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private String paymentId;

    @Schema(description = "처리 결과 상태. 부분 취소든 전체 취소든 성공하면 항상 CANCEL로 확정된다.",
            example = "CANCEL")
    private TicketOrderStatus status;

    @Schema(description = "실제로 환불된 금액", example = "45000")
    private Long refundAmount;

    @Schema(description = "취소 수수료 — 취소 전 결제 잔액에서 실제 환불액을 뺀 값. 관람일까지 남은 일수 " +
            "기준 환불 정책상 공제된 금액이다(별도의 정률 수수료가 따로 있는 것이 아니라, 환불 비율 정책 " +
            "자체가 곧 취소 수수료 산정 기준이다).", example = "5000")
    private Long cancelFeeAmount;

    @Schema(description = "환불 수단 — 결제 확정 시점에 저장해 둔 결제수단 대분류 라벨(예: \"카드\", \"간편결제(kakaopay)\"). " +
            "카드사명 등 세부 정보는 저장하지 않아 제공하지 않는다. 무료 주문 등 결제수단 자체가 없으면 null.",
            example = "카드", nullable = true)
    private String refundMethod;

    @Schema(description = "환불 처리 예상 기간 안내 문구 — refundMethod를 기준으로 한 참고용 안내다(실시간 " +
            "조회값이 아니다). 기간 안내가 정해지지 않은 결제수단이거나 결제수단이 없으면 null.",
            example = "2일 ~ 5일 — 카드사에서 결제 승인을 취소하는 기간이 필요합니다.", nullable = true)
    private String expectedRefundPeriod;

    @Schema(description = "취소 처리(DB CANCEL 확정)가 완료된 시각")
    private LocalDateTime cancelledAt;
}
