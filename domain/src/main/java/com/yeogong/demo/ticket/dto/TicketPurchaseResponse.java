package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
@Schema(description = "티켓 구매 응답")
public class TicketPurchaseResponse {

    @Schema(description = "예매 직후 주문 상태 — SUCCESS면 무료 주문으로 이미 확정 완료된 것이라 " +
            "결제·결제확인(confirm) 절차가 필요 없다. PENDING이면 기존대로 결제 후 /ticket/confirm 호출이 필요하다.",
            example = "PENDING")
    private TicketOrderStatus status;

    @Schema(description = "PortOne 결제창 호출(PortOne.requestPayment)에 그대로 넘겨야 하는 paymentId. " +
            "무료 주문(status=SUCCESS)은 실제 결제가 없어 쓸 일이 없지만, 값 자체는 항상 발급되어 있다. " +
            "이후 결제 확인/취소/현금영수증 조회 등 이 주문을 다시 참조하는 모든 API는 이 paymentId를 식별자로 사용한다(orderId는 노출하지 않음).",
            example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private String paymentId;

    @Schema(description = "상품명 — 공연명에 이번 주문의 총 티켓 매수를 포함한 표시용 문자열. " +
            "PortOne 결제창의 상품명으로 그대로 사용할 수 있다.", example = "마술피리 2매")
    private String productName;

    @Schema(description = "총 구매 금액(할인 적용 후, 결제해야 할 실제 금액). 무료 주문(status=SUCCESS)은 0.",
            example = "50000")
    private Long purchaseAmount;

    @Schema(description = "구매자 이름 — order에 기록된 예매자(실제 관람자) 성명이 아니라, " +
            "결제를 진행한 로그인 회원(토큰 주인) 본인의 이름이다. 유료 주문은 값이 없으면 구매 단계에서 400으로 막히므로 항상 있고, 무료 주문은 null일 수 있다.", example = "홍길동")
    private String buyerName;

    @Schema(description = "구매자 전화번호 — 결제를 진행한 로그인 회원(토큰 주인) 본인의 전화번호(관객 직접 입력값은 하이픈 없는 숫자). " +
            "유료 주문은 항상 있고, 무료 주문은 null일 수 있다.",
            example = "01012345678")
    private String buyerPhoneNumber;

    @Schema(description = "구매자 이메일 — 결제를 진행한 로그인 회원(토큰 주인) 본인의 이메일.",
            example = "hong@example.com")
    private String buyerEmail;
}
