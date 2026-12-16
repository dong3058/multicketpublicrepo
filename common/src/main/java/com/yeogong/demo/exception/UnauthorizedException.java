package com.yeogong.demo.exception;

/** 로그인(인증) 자체가 안 된 상태에서 호출된 경우 — 401로 처리된다. */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
