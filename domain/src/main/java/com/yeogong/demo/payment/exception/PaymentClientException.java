package com.yeogong.demo.payment.exception;

/**
 * 결제건 미조회 외의 PortOne API 호출 실패를 감싸는 예외.
 */
public class PaymentClientException extends RuntimeException {

    public PaymentClientException(String message, Throwable cause) {
        super(message, cause);
    }
}
