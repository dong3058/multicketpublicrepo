package com.yeogong.demo.payment.dto;

import com.yeogong.demo.payment.BankCode;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 가상계좌 결제건 환불 시 입금 계좌 정보. PortOne API의 {@code refundAccount}와 필드가 같다.
 *
 * <p>예전엔 PortOne SDK 타입을 요청 DTO에 그대로 썼는데, 도메인이 SDK를 의존하지 않도록 같은 필드를 갖는 도메인
 * 레코드로 바꿨다. infra 모듈의 {@code PaymentClientService}가 SDK 타입으로 변환한다.</p>
 */
public record CancelPaymentBodyRefundAccount(
        @Schema(description = "은행") BankCode bank,
        @Schema(description = "계좌번호") String number,
        @Schema(description = "예금주") String holderName,
        @Schema(description = "예금주 연락처") String holderPhoneNumber
) {
}
