package com.yeogong.demo.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * refresh 토큰 기반 access 토큰 재발급({@code TokenRefreshService})이 실패했을 때 던진다 —
 * 토큰 자체가 무효/만료/카테고리 불일치이거나, Redis에 저장된 세션과 일치하지 않거나(로그아웃/다른
 * 기기), 회원 상태가 재발급을 허용하지 않는 경우 전부 이 예외 하나로 묶는다. 클라이언트가 해야 할 일은
 * 언제나 동일(재로그인)하므로 메시지/코드는 세분화하지 않지만, BANNED(정지) 회원만은 다른 케이스와
 * 마찬가지로 JwtAuthFilter(§5)가 이미 403으로 응답하고 있어 이 경로도 401 대신 403으로 맞춘다
 * (LoginFilter의 로컬 로그인 BANNED 케이스도 동일하게 403 — CustomUserDetailService 참고).
 */
@Getter
public class RefreshTokenInvalidException extends RuntimeException {

    private final HttpStatus httpStatus;

    public RefreshTokenInvalidException(String message) {
        this(message, HttpStatus.UNAUTHORIZED);
    }

    public RefreshTokenInvalidException(String message, HttpStatus httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }
}
