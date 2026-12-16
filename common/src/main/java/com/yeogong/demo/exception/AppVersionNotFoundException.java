package com.yeogong.demo.exception;

/**
 * {@code GET /app-version/current} 조회 시점에 해당 플랫폼으로 등록된 버전이 하나도 없을 때
 * {@code AppVersionService.getCurrentVersion}이 던진다. 순수 {@code RuntimeException}이면
 * {@code GlobalExceptionHandler#handleRuntimeException}(500)으로 떨어지므로, "아직 등록 안 됨"이라는
 * 정상적인 404 케이스를 구분하기 위해 별도 타입으로 뺀다.
 */
public class AppVersionNotFoundException extends RuntimeException {

    public AppVersionNotFoundException(String message) {
        super(message);
    }
}
