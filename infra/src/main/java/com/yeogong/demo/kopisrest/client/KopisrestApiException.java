package com.yeogong.demo.kopisrest.client;

/** kopisrest 호출 실패(HTTP 통신 오류 또는 {@code statusCode != "0000"}). */
public class KopisrestApiException extends RuntimeException {
    public KopisrestApiException(String message) {
        super(message);
    }

    public KopisrestApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
