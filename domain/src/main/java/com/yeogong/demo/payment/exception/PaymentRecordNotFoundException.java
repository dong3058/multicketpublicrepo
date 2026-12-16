package com.yeogong.demo.payment.exception;

/**
 * PortOne에 결제건 자체가 존재하지 않는 경우({@link io.portone.sdk.server.errors.PaymentNotFoundException})
 * 별도로 구분해서 처리할 수 있도록 {@code PaymentClientService}가 던지는 예외.
 */
public class PaymentRecordNotFoundException extends RuntimeException {

    public PaymentRecordNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
