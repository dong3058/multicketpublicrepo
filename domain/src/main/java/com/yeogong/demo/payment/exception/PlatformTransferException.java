package com.yeogong.demo.payment.exception;

/** 정산 이체(PG 지급요청, {@code PlatformTransferClientService}) 호출 실패 시 던져진다. */
public class PlatformTransferException extends RuntimeException {

    public PlatformTransferException(String message, Throwable cause) {
        super(message, cause);
    }
}
