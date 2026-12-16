package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.exception.PaymentWebhookVerificationException;
import com.yeogong.demo.payment.port.PaymentWebhookVerifier;
import io.portone.sdk.server.errors.WebhookVerificationException;
import io.portone.sdk.server.webhook.WebhookVerifier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@link PaymentWebhookVerifier}의 PortOne 구현 — SDK의 {@link WebhookVerifier}(Svix 서명 검증)를 감싸고,
 * 검증 실패 예외를 도메인 예외로 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class PortOnePaymentWebhookVerifier implements PaymentWebhookVerifier {

    private final WebhookVerifier webhookVerifier;

    @Override
    public void verify(String rawBody, String webhookId, String webhookSignature, String webhookTimestamp)
            throws PaymentWebhookVerificationException {
        try {
            webhookVerifier.verify(rawBody, webhookId, webhookSignature, webhookTimestamp);
        } catch (WebhookVerificationException e) {
            throw new PaymentWebhookVerificationException(e.getMessage(), e);
        }
    }
}
