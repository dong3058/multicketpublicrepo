package com.yeogong.demo.exception;

import lombok.Getter;
import org.springframework.security.core.AuthenticationException;

/**
 * 존재하지 않는(또는 이 로그인 방식으로는 존재하지 않는) 회원.
 *
 * <p>{@code RuntimeException}이 아니라 {@link AuthenticationException}을 상속한다 — 로컬 로그인
 * ({@code CustomUserDetailService.loadUserByUsername})과 OAuth2 브라우저 리다이렉트 로그인
 * ({@code CustomOAuth2Service}/{@code CustomOidcOAuth2Service}#loadUser)은 둘 다 Spring Security의
 * 인증 필터 체인(ProviderManager → AbstractAuthenticationProcessingFilter) 안에서 이 예외를 던지는데,
 * 그 체인은 {@code AuthenticationException}만 {@code unsuccessfulAuthentication}/
 * {@code AuthenticationFailureHandler}로 정상 라우팅한다. 예전에 순수 {@code RuntimeException}이었을
 * 때는 이 필터 체인 밖으로 그대로 새어나가 500으로 떨어졌다(task.md 4-1) —
 * {@code CustomOAuth2LoginFailer}가 이미 "이 예외는 AuthenticationException으로 온다"고 가정하고
 * 작성돼 있던 것도 이 상속관계가 원래 의도였음을 보여준다.
 *
 * <p>필터 체인 밖(일반 {@code @Service}/{@code @Controller} 흐름 — {@code SocialAuthService},
 * {@code MemberService} 등)에서 던져지는 경우는 이 변경과 무관하게 그대로
 * {@code GlobalExceptionHandler#handleNonMemberException}(404)로 처리된다.
 */
@Getter
public class NonMemberException extends AuthenticationException {

    /** 로컬 로그인 실패 사유 코드 — 로컬 로그인 경로가 아니면 null. */
    private final LoginFailureCode code;

    public NonMemberException(String message) {
        this(message, null);
    }

    public NonMemberException(String message, LoginFailureCode code) {
        super(message);
        this.code = code;
    }
}
