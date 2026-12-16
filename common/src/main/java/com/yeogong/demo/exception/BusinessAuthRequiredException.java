package com.yeogong.demo.exception;

/** {@link com.yeogong.demo.util.annotation.RequireBusinessAuth}가 붙은 메서드에서 creator의 계좌 인증이 완료되지 않았을 때 던진다. */
public class BusinessAuthRequiredException extends RuntimeException {

    public BusinessAuthRequiredException(String message) {
        super(message);
    }
}
