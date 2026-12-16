package com.yeogong.demo.payment.controller;

import com.yeogong.demo.payment.service.PaymentWebhookService;
import com.yeogong.demo.payment.exception.PaymentWebhookVerificationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Webhook", description = "PortOne 결제 웹훅 수신 API")
@RestController
@RequiredArgsConstructor
@Slf4j
public class WebhookController {

    private final PaymentWebhookService paymentWebhookService;

    /**
     * PortOne 결제 웹훅 수신 엔드포인트.
     *
     * <ul>
     *   <li>서명 검증 실패 → 400 (PortOne이 재시도하지 않음)</li>
     *   <li>비즈니스 로직 예외 → 500 (PortOne 재시도 유도)</li>
     *   <li>정상 처리 → 200</li>
     * </ul>
     *
     * <p>서명 검증을 위해 rawBody를 {@code String}으로 수신한다.</p>
     */
    @Operation(
        summary = "PortOne 웹훅 수신",
        description = "Transaction.Paid / Transaction.Failed / Transaction.Cancelled 이벤트를 처리합니다. " +
                      "Transaction.PartialCancelled도 Transaction.Cancelled와 동일하게 취급해 주문 전체를 " +
                      "CANCEL로 확정합니다(별도 부분 환불은 지원하지 않음). " +
                      "그 외 이벤트(Transaction.VirtualAccountIssued 등)는 로그만 남기고 처리하지 않습니다."
    )
    @PostMapping(path = "/portone-webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> handleWebhook(
            @RequestBody String rawBody,
            HttpServletRequest request) {

        log.info("[Webhook] PortOne 웹훅 수신");
        try {
            paymentWebhookService.handleWebhook(rawBody, request);
        } catch (PaymentWebhookVerificationException e) {
            log.warn("웹훅 서명 검증 실패: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        } catch (Exception e) {
            log.error("웹훅 처리 중 예상치 못한 오류 발생: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        return ResponseEntity.ok().build();
    }
}
