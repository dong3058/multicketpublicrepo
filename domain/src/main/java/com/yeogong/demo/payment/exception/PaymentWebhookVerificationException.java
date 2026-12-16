package com.yeogong.demo.payment.exception;

/**
 * PG 웹훅 서명 검증 실패. 컨트롤러가 잡아 400으로 응답한다(PortOne이 재시도하지 않게).
 *
 * <p>PortOne SDK의 {@code WebhookVerificationException}을 infra 모듈이 이 예외로 바꿔 던진다.</p>
 */
public class PaymentWebhookVerificationException extends Exception {

    public PaymentWebhookVerificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
