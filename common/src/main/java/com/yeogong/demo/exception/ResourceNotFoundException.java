package com.yeogong.demo.exception;

/** 요청한 리소스(회원/공연 등)가 존재하지 않는 경우 — 404로 처리된다. */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
