package com.yeogong.demo.exception;

/** {@link com.yeogong.demo.util.annotation.RateLimited}가 붙은 메서드에서 버킷 토큰 소진 시 던진다. */
public class RateLimitExceededException extends RuntimeException {

    public RateLimitExceededException(String message) {
        super(message);
    }
}
