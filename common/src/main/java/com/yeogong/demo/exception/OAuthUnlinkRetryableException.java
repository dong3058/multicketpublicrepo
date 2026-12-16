package com.yeogong.demo.exception;

/**
 * {@code MemberOAuthUnlinkService}가 provider unlink 호출에서 재시도 가능한 실패(5xx/타임아웃 등)를
 * 만났을 때만 던진다 — {@code RabbitMqManager}의 outboxEventQueue 소비 로직(MEMBER_DELETE 분기)이
 * 이 예외를 그대로 전파시키면 기존 {@code batchRetryOperationsInterceptor}가 재시도 후
 * inbox_event를 FAILED로 남기고 DLQ로 격리한다. 4xx(이미 무효화된 토큰 등)는 재시도가 무의미하므로
 * 이 예외를 던지지 않는다.
 */
public class OAuthUnlinkRetryableException extends RuntimeException {
    public OAuthUnlinkRetryableException(String message) {
        super(message);
    }
}
