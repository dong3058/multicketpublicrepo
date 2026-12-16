package com.yeogong.demo.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * 구글/애플 SDK 토큰 교환({@code GoogleTokenExchangeClient}/{@code AppleTokenExchangeClient},
 * {@code POST /api/member/oauth2/login})이 실패했을 때 쓰는 예외(task.md 4-2).
 *
 * <p>예전에는 이 실패가 전부 {@link NonMemberException}(404)으로 떨어졌는데, 앱이 404를 "없는
 * 리소스"로 해석해 재로그인 유도가 아니라 다른 처리를 타는 문제가 있었다. provider가 4xx로
 * 거부하면(코드가 잘못됐거나 이미 만료됨 등 — 우리 쪽 요청 자체의 문제) 400, provider가 5xx를
 * 주거나 응답 자체를 못 읽으면(provider 쪽 문제) 502로 구분한다.
 *
 * <p>{@code providerError}에는 provider(구글 OAuth2/애플)가 내려준 원본 {@code error} 필드값
 * (예: {@code invalid_grant})을 그대로 담아 응답 data와 로그에서 원인 진단에 바로 쓸 수 있게 한다.
 */
@Getter
public class SocialTokenExchangeException extends RuntimeException {

    private final HttpStatus status;
    private final String providerError;

    public SocialTokenExchangeException(String message, HttpStatus status, String providerError) {
        super(message);
        this.status = status;
        this.providerError = providerError;
    }
}
