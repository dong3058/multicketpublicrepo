package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
@Schema(description = "취소 예상 금액 조회 응답")
public class CancelAmountPreviewResponse {

    @Schema(description = "결제 ID (PortOne paymentId)", example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c")
    private String paymentId;

    @Schema(description = "지금 취소를 진행하면 환불될 예상 금액 — 관람일까지 남은 일수 기준 환불 정책 적용",
            example = "50000")
    private Long expectedRefundAmount;

    @Schema(description = "취소 전 결제 잔액(취소 가능 금액) — PortOne 취소 API의 잔액 일치 검증에 쓰이는 값",
            example = "50000")
    private Long currentCancelableAmount;

    @Schema(description = "이 조회 결과가 실제 취소 처리(POST /order/ticket/cancel)에 유효한 유효시간(분). " +
            "이 시간이 지나면 다시 조회해야 한다.", example = "10")
    private long validForMinutes;

    @Schema(description = "취소 수수료 — currentCancelableAmount에서 expectedRefundAmount를 뺀 값. " +
            "관람일까지 남은 일수 기준 환불 정책상 공제되는 금액이다(별도의 정률 수수료가 따로 있는 것이 " +
            "아니라, 환불 비율 정책 자체가 곧 취소 수수료 산정 기준이다).", example = "5000")
    private Long cancelFeeAmount;

    @Schema(description = "환불 수단 — 결제 확정 시점에 저장해 둔 결제수단 대분류 라벨(예: \"카드\", \"간편결제(kakaopay)\"). " +
            "카드사명 등 세부 정보는 저장하지 않아 제공하지 않는다. 무료 주문 등 결제수단 자체가 없으면 null.",
            example = "카드", nullable = true)
    private String refundMethod;

    @Schema(description = "환불 처리 예상 기간 안내 문구 — refundMethod를 기준으로 한 참고용 안내다(실시간 " +
            "조회값이 아니다). 기간 안내가 정해지지 않은 결제수단이거나 결제수단이 없으면 null.",
            example = "2일 ~ 5일 — 카드사에서 결제 승인을 취소하는 기간이 필요합니다.", nullable = true)
    private String expectedRefundPeriod;

    @Schema(description = "취소 가능 마감 시각 — 이 시각(공연 시작 시각) 이후로는 취소할 수 없다. " +
            "회차 정보가 없는(과거 데이터 등) 주문은 마감 시각을 판단할 근거가 없어 null(=제한 없음으로 처리됨).",
            nullable = true)
    private LocalDateTime cancelableUntil;

    @Schema(description = "취소 유효시각 — 이 조회 결과로 실제 취소 처리(POST /order/ticket/cancel)를 " +
            "할 수 있는 마감 시각(=이 조회 시점 + validForMinutes분). cancelableUntil(공연 시작 시각)과는 " +
            "별개 개념이다 — 이 시각이 지나면 캐시가 만료되어 다시 조회해야 한다.",
            example = "2025-01-01T12:10:00")
    private LocalDateTime cancelValidUntil;
}
