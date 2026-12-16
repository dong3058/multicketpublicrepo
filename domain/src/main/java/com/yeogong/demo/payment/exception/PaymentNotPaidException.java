package com.yeogong.demo.payment.exception;

/**
 * 아직 {@code PAID}(승인 완료) 상태가 아닌 PortOne 결제건에 취소를 요청한 경우
 * ({@link io.portone.sdk.server.errors.PaymentNotPaidException}) 별도로 구분해서 처리할 수 있도록
 * {@code com.yeogong.demo.payment.service.PaymentClientService}가 던지는 예외.
 *
 * <p>{@link PaymentClientException}의 하위 타입이라 별도 처리를 하지 않는 호출부에서는 기존과 동일하게
 * {@code PaymentClientException}으로 잡힌다 — 취소 API를 감싸는 호출부만 선택적으로 더 구체적으로 잡아
 * "승인 전이라 취소가 무의미함"을 PG사 오류 등 진짜 알 수 없는 실패와 구분할 수 있다.</p>
 */
public class PaymentNotPaidException extends PaymentClientException {

    public PaymentNotPaidException(String message, Throwable cause) {
        super(message, cause);
    }
}
