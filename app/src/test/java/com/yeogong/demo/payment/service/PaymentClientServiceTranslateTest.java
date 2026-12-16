package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentClientException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.exception.PgProviderFailureException;
import io.portone.sdk.server.errors.PaymentAlreadyCancelledError;
import io.portone.sdk.server.errors.PaymentNotFoundError;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import io.portone.sdk.server.errors.PgProviderError;
import io.portone.sdk.server.errors.PgProviderException;
import io.portone.sdk.server.payment.CancelRequester;
import io.portone.sdk.server.payment.PaymentClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code PaymentClientService.translate()}의 4갈래 예외 분류 검증.
 *
 * <p>{@code PaymentCircuitBreakerConfig}는 이 중 {@link PgProviderFailureException}만
 * 서킷브레이커 실패로 집계하므로, 이 분류가 어긋나면 서킷브레이커가 엉뚱한 기준으로
 * 열리거나(무관한 오류로 오픈) 안 열리게(PG사 오류를 놓침) 된다.</p>
 */
@ExtendWith(MockitoExtension.class)
class PaymentClientServiceTranslateTest {

    @Mock
    private PaymentClient paymentClient;

    private PaymentClientService paymentClientService;

    @BeforeEach
    void setUp() {
        paymentClientService = new PaymentClientService(paymentClient);
    }

    @Test
    @DisplayName("PaymentNotFoundException → PaymentRecordNotFoundException (서킷브레이커 미집계)")
    void paymentNotFound_translatesToRecordNotFound() {
        when(paymentClient.getPayment(anyString()))
                .thenReturn(CompletableFuture.failedFuture(
                        new PaymentNotFoundException(new PaymentNotFoundError("결제건 없음"))));

        assertThatThrownBy(() -> paymentClientService.getPayment("1"))
                .isInstanceOf(PaymentRecordNotFoundException.class)
                .isNotInstanceOf(PgProviderFailureException.class);
    }

    @Test
    @DisplayName("PaymentAlreadyCancelledException → PaymentAlreadyCancelledException (PaymentClientException 하위, 서킷브레이커 미집계)")
    void alreadyCancelled_translatesToPaymentAlreadyCancelledException() {
        when(paymentClient.getPayment(anyString()))
                .thenReturn(CompletableFuture.failedFuture(
                        new io.portone.sdk.server.errors.PaymentAlreadyCancelledException(
                                new PaymentAlreadyCancelledError("이미 취소된 결제건"))));

        assertThatThrownBy(() -> paymentClientService.getPayment("1"))
                .isInstanceOf(PaymentAlreadyCancelledException.class)
                .isInstanceOf(PaymentClientException.class)
                .isNotInstanceOf(PgProviderFailureException.class);
    }

    @Test
    @DisplayName("PgProviderException → PgProviderFailureException (서킷브레이커 집계 대상)")
    void pgProviderError_translatesToPgProviderFailure() {
        when(paymentClient.getPayment(anyString()))
                .thenReturn(CompletableFuture.failedFuture(
                        new PgProviderException(new PgProviderError("PG사 오류", "PG001", "카드사 응답 메시지"))));

        assertThatThrownBy(() -> paymentClientService.getPayment("1"))
                .isInstanceOf(PgProviderFailureException.class);
    }

    @Test
    @DisplayName("cancelPaymentByAdmin — 관리자 자동 취소는 skipWebhook=true로 요청해 Cancelled 웹훅이 오지 않게 한다(호출부가 FAIL 직접 확정)")
    void cancelPaymentByAdmin_requestsWithSkipWebhookTrue() {
        when(paymentClient.cancelPayment(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        paymentClientService.cancelPaymentByAdmin("pay-1", 1_000L);

        verify(paymentClient).cancelPayment(eq("pay-1"), isNull(), isNull(), isNull(), anyString(),
                eq(CancelRequester.Admin.INSTANCE), isNull(), eq(1_000L), isNull(), isNull(), eq(true));
    }

    @Test
    @DisplayName("그 외 오류(타임아웃 등) → PaymentClientException (서킷브레이커 미집계)")
    void otherError_translatesToPaymentClientException() {
        when(paymentClient.getPayment(anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("simulated timeout")));

        assertThatThrownBy(() -> paymentClientService.getPayment("1"))
                .isInstanceOf(PaymentClientException.class)
                .isNotInstanceOf(PgProviderFailureException.class)
                .isNotInstanceOf(PaymentRecordNotFoundException.class);
    }
}
