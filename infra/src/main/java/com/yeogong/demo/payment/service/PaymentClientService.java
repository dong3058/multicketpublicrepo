package com.yeogong.demo.payment.service;

import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentClientException;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.exception.PgProviderFailureException;
import com.yeogong.demo.payment.dto.CancelPaymentBodyRefundAccount;
import com.yeogong.demo.payment.dto.PaymentCancelRequest;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.port.PgPayment;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.portone.sdk.server.common.Currency;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import io.portone.sdk.server.errors.PgProviderException;
import io.portone.sdk.server.payment.CancelledPayment;
import io.portone.sdk.server.payment.CancelRequester;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.PartialCancelledPayment;
import io.portone.sdk.server.payment.Payment;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.payment.PromotionDiscountRetainOption;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.CompletionException;

/**
 * {@link PaymentClient} 호출을 한 곳에 모은 {@link PaymentGateway} 구현체 — 도메인은 포트만 의존하고,
 * PortOne SDK 타입(결제건·취소 응답·은행·프로모션 옵션)과 도메인 타입 사이의 변환은 여기서 한다.
 *
 * <p>{@code CompletableFuture#join()} 실패 시 원인 예외는 {@link CompletionException}으로
 * 감싸지는데, {@link #translate}가 그 원인을 다섯 갈래로 분류한다:</p>
 * <ul>
 *   <li>결제건 자체가 조회되지 않는 케이스({@link PaymentNotFoundException}) →
 *       {@link PaymentRecordNotFoundException} — 호출자가 별도 catch로 구분 처리한다.</li>
 *   <li>이미 취소된 결제건에 취소를 재요청한 케이스({@code io.portone.sdk.server.errors.PaymentAlreadyCancelledException}) →
 *       {@link PaymentAlreadyCancelledException} — 웹훅 재전송 등으로 인한 중복 취소 요청을 호출자가
 *       실패가 아닌 멱등 성공으로 구분 처리할 수 있게 한다.</li>
 *   <li>아직 {@code PAID}가 아닌 결제건에 취소를 요청한 케이스({@code io.portone.sdk.server.errors.PaymentNotPaidException}) →
 *       {@link PaymentNotPaidException} — 수동 승인 전(PortOne {@code READY} 상태) 취소 시도를 호출자가
 *       "취소할 결제가 없음"으로 구분 처리할 수 있게 한다.</li>
 *   <li>PG사(결제대행사 자체) 오류({@link PgProviderException}) → {@link PgProviderFailureException} —
 *       {@code PaymentCircuitBreakerConfig}가 서킷브레이커 실패 집계 대상을 이 예외로 좁혀뒀으므로,
 *       PG사 오류만 서킷브레이커를 연다(타임아웃 등 그 외 오류는 열지 않는다).</li>
 *   <li>그 외 실패 → {@link PaymentClientException}.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentClientService implements PaymentGateway {

    private static final String ADMIN_AUTO_CANCEL_REASON = "결제 검증 실패 - 자동 취소";

    private final PaymentClient paymentClient;

    @Override
    @CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
    public PgPayment getPayment(String paymentId) {
        try {
            return toPgPayment(paymentClient.getPayment(paymentId).join());
        } catch (CompletionException e) {
            throw translate("결제 조회", paymentId, e);
        }
    }

    @Override
    @CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
    public Instant confirmPayment(String paymentId, String paymentToken, Long amount) {
        try {
            return paymentClient.confirmPayment(
                    paymentId, paymentToken,
                    null, Currency.Krw.INSTANCE, amount,
                    null, true, false
            ).join().getPaidAt();
        } catch (CompletionException e) {
            throw translate("결제 확정", paymentId, e);
        }
    }

    /**
     * 고객 요청에 의한 결제 취소.
     *
     * <p>{@code amount}/{@code currentCancelableAmount}는 더 이상 {@link PaymentCancelRequest}에
     * 담겨 오지 않는다 — 소비자 직접 취소 경로는 이 값을 호출부({@code PaymentService#cancelPayment})가
     * Redis에 캐싱해둔 예상 취소 금액에서 뽑아 별도 파라미터로 넘긴다.</p>
     */
    @Override
    @CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
    public void cancelPayment(PaymentCancelRequest request, Long amount, Long currentCancelableAmount,
                                                String requesterEmail, String paymentId) {
        try {
            paymentClient.cancelPayment(
                    paymentId,
                    amount,
                    request.getTaxFreeAmount(),
                    request.getVatAmount(),
                    request.getReason(),
                    CancelRequester.Customer.INSTANCE,
                    toPortOne(request.getPromotionDiscountRetainOption()),
                    currentCancelableAmount,
                    toPortOne(request.getCancelPaymentBodyRefundAccount()),
                    requesterEmail, false
            ).join();
        } catch (CompletionException e) {
            throw translate("결제 취소", paymentId, e);
        }
    }

    /**
     * 관리자가 회원을 대신해 직접 요청하는 결제 취소(환불) — {@link #cancelPaymentByAdmin}과 달리
     * 검증 실패로 시스템이 자동으로 취소하는 경로가 아니라, 관리자 콘솔에서 실제 사유를 입력해
     * 실행하는 환불이다. 취소 사유·요청자 이메일은 호출부(관리자 계정 기준)가 그대로 넘긴다.
     *
     * <p>{@code amount}는 {@link com.yeogong.demo.payment.dto.AdminOrderRefundRequest}의 값을,
     * {@code currentCancelableAmount}는 주문의 {@code paidAmount}를 호출부가 그대로 넘긴다.</p>
     */
    @Override
    @CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
    public void cancelPaymentAsAdmin(PaymentCancelRequest request, Long amount, Long currentCancelableAmount,
                                                       String requesterEmail, String paymentId) {
        try {
            paymentClient.cancelPayment(
                    paymentId,
                    amount,
                    request.getTaxFreeAmount(),
                    request.getVatAmount(),
                    request.getReason(),
                    CancelRequester.Admin.INSTANCE,
                    toPortOne(request.getPromotionDiscountRetainOption()),
                    currentCancelableAmount,
                    toPortOne(request.getCancelPaymentBodyRefundAccount()),
                    requesterEmail, false
            ).join();
        } catch (CompletionException e) {
            throw translate("관리자 결제 취소", paymentId, e);
        }
    }

    /** 검증 실패 등으로 시스템이 대신 취소하는 관리자 취소 (배치 만료 처리 / confirm 금액 불일치 공용). */
    @Override
    @CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
    public void cancelPaymentByAdmin(String paymentId, Long currentCancelableAmount) {
        try {
            paymentClient.cancelPayment(
                    paymentId, null, null, null,
                    ADMIN_AUTO_CANCEL_REASON,
                    CancelRequester.Admin.INSTANCE,
                    // skipWebhook=true — 호출부(PENDING 만료 처리·confirm 금액 불일치)가 FAIL을 직접 확정하므로
                    // Cancelled 웹훅이 뒤늦게 와 FAIL 주문에 대한 취소 보고 불일치로 오탐되지 않게 웹훅을 끈다.
                    null, currentCancelableAmount, null, null, true
            ).join();
        } catch (CompletionException e) {
            throw translate("관리자 자동 취소", paymentId, e);
        }
    }

    /** SDK 결제건을 도메인이 쓰는 필드만 담은 {@link PgPayment}로 바꾼다. */
    private PgPayment toPgPayment(Payment payment) {
        String typeName = payment.getClass().getSimpleName();
        String methodLabel = payment instanceof Payment.Recognized recognized
                ? PaymentMethodLabelResolver.describe(recognized.getMethod())
                : null;
        if (payment instanceof PaidPayment paid) {
            return new PgPayment(PgPayment.Status.PAID, typeName, paid.getAmount().getTotal(), paid.getPaidAt(),
                    null, null, paid.getReceiptUrl(), methodLabel);
        }
        if (payment instanceof CancelledPayment cancelled) {
            return new PgPayment(PgPayment.Status.CANCELLED, typeName, null, null, cancelled.getCancelledAt(),
                    cancelled.getAmount().getCancelled(), cancelled.getReceiptUrl(), methodLabel);
        }
        if (payment instanceof PartialCancelledPayment partial) {
            return new PgPayment(PgPayment.Status.PARTIAL_CANCELLED, typeName, null, null, partial.getCancelledAt(),
                    partial.getAmount().getCancelled(), partial.getReceiptUrl(), methodLabel);
        }
        return new PgPayment(PgPayment.Status.OTHER, typeName, null, null, null, null, null, methodLabel);
    }

    private static io.portone.sdk.server.payment.PromotionDiscountRetainOption toPortOne(
            com.yeogong.demo.payment.dto.PromotionDiscountRetainOption option) {
        if (option == null) {
            return null;
        }
        return switch (option) {
            case RETAIN -> PromotionDiscountRetainOption.Retain.INSTANCE;
            case RELEASE -> PromotionDiscountRetainOption.Release.INSTANCE;
        };
    }

    private static io.portone.sdk.server.payment.CancelPaymentBodyRefundAccount toPortOne(
            CancelPaymentBodyRefundAccount account) {
        if (account == null) {
            return null;
        }
        return new io.portone.sdk.server.payment.CancelPaymentBodyRefundAccount(
                account.bank() != null ? PortOneBankMapper.toPortOneBank(account.bank()) : null,
                account.number(), account.holderName(), account.holderPhoneNumber());
    }

    private RuntimeException translate(String action, String paymentId, CompletionException e) {
        Throwable cause = e.getCause() != null ? e.getCause() : e;
        if (cause instanceof PaymentNotFoundException) {
            log.warn("[PaymentClient] {} 실패 — PortOne에 결제건 없음, paymentId={}", action, paymentId);
            return new PaymentRecordNotFoundException(
                    action + " 실패 - 결제건을 찾을 수 없습니다. paymentId=" + paymentId, cause);
        }
        if (cause instanceof io.portone.sdk.server.errors.PaymentAlreadyCancelledException) {
            log.info("[PaymentClient] {} 실패 — 이미 취소된 결제건, paymentId={}", action, paymentId);
            return new PaymentAlreadyCancelledException(
                    action + " 실패 - 이미 취소된 결제건입니다. paymentId=" + paymentId, cause);
        }
        if (cause instanceof io.portone.sdk.server.errors.PaymentNotPaidException) {
            log.warn("[PaymentClient] {} 실패 — 아직 승인(PAID)되지 않은 결제건, paymentId={}", action, paymentId);
            return new PaymentNotPaidException(
                    action + " 실패 - 아직 승인되지 않은 결제입니다. paymentId=" + paymentId, cause);
        }
        if (cause instanceof PgProviderException pgProviderException) {
            String pgCode = pgProviderException.getPgCode();
            String pgMessage = pgProviderException.getPgMessage();
            if (pgCode == null && pgMessage == null) {
                // PortOne이 pgCode/pgMessage를 아예 내려주지 않는 경우가 있다(PG사 응답 자체가
                // 비어있었거나 PortOne이 파싱하지 못한 케이스) — 이때 exception 객체엔 더 뽑아낼 필드가
                // 없으므로(PgProviderException/PgProviderError 필드는 message/pgCode/pgMessage뿐, cause
                // 체인도 항상 null) 스택트레이스라도 이 시점에 남겨 PortOne 문의 시 taskId/발생 시각을
                // 정확히 짚을 수 있게 한다.
                log.error("[PaymentClient] {} 실패 — PG사 오류(PortOne이 pgCode/pgMessage 미제공), paymentId={}",
                        action, paymentId, cause);
            } else {
                log.error("[PaymentClient] {} 실패 — PG사 오류, paymentId={}, pgCode={}, pgMessage={}",
                        action, paymentId, pgCode, pgMessage, cause);
            }
            return new PgProviderFailureException(
                    action + " 중 PG사 오류가 발생했습니다. paymentId=" + paymentId, cause);
        }
        log.error("[PaymentClient] {} 실패 — paymentId={}, reason={}", action, paymentId, cause.getMessage(), cause);
        return new PaymentClientException(action + " 중 오류가 발생했습니다. paymentId=" + paymentId, cause);
    }
}
