package com.yeogong.demo.payment.exception;

/**
 * PG사(결제대행사 자체, 예: 카드사)에서 보고한 오류만 별도로 구분하는 예외.
 *
 * <p>{@code com.yeogong.demo.payment.service.PaymentClientService#translate}에서
 * PortOne SDK의 {@code io.portone.sdk.server.errors.PgProviderException}을 감지했을 때만 던진다.
 * {@code PaymentCircuitBreakerConfig}가 서킷브레이커의 실패 집계 대상을 이 예외로 좁혀두므로,
 * 타임아웃 등 그 외 PortOne 오류({@link PaymentClientException})는 서킷브레이커를 열지 않는다.</p>
 */
public class PgProviderFailureException extends RuntimeException {

    public PgProviderFailureException(String message, Throwable cause) {
        super(message, cause);
    }
}
