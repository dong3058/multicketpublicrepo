package com.yeogong.demo.exception;

/** 로그인은 돼 있지만 해당 리소스/기능에 대한 권한·소유권이 없는 경우 — 403으로 처리된다. */
public class AccessForbiddenException extends RuntimeException {

    public AccessForbiddenException(String message) {
        super(message);
    }
}
