package com.yeogong.demo.payment.port;

import com.yeogong.demo.payment.exception.PaymentWebhookVerificationException;

/**
 * PG(PortOne) 웹훅 서명 검증.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code PortOnePaymentWebhookVerifier}이다.</p>
 */
public interface PaymentWebhookVerifier {

    /**
     * @throws PaymentWebhookVerificationException 서명이 맞지 않거나 헤더가 빠진 경우
     */
    void verify(String rawBody, String webhookId, String webhookSignature, String webhookTimestamp)
            throws PaymentWebhookVerificationException;
}
