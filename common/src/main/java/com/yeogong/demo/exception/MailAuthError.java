package com.yeogong.demo.exception;

import lombok.Getter;
import org.springframework.security.core.AuthenticationException;

/**
 * 로그인 시도한 회원이 휴면(FROZEN)이거나 이메일 인증이 아직 안 끝나 메일 인증코드를 재발급한 경우.
 *
 * <p>{@link NonMemberException}과 동일한 이유로 {@code RuntimeException}이 아니라
 * {@link AuthenticationException}을 상속한다 — 자세한 내용은 {@link NonMemberException}의 javadoc 참고.
 */
@Getter
public class MailAuthError extends AuthenticationException {

    /** 동결(FROZEN) 계정이 로그인했을 때의 안내 — 동결 사유가 로그인 또는 비밀번호 재설정 인증 5회 실패이고, 인증 메일이 이미 발송된 상태다. */
    public static final String FROZEN_MESSAGE =
            "로그인 또는 비밀번호 재설정 실패로 동결 처리된 계정입니다. 이메일로 발송된 인증코드로 동결을 해제해주세요";

    /** 로컬 로그인 실패 사유 코드 — 로컬 로그인 경로가 아니면 null. */
    private final LoginFailureCode code;

    public MailAuthError(String message) {
        this(message, null);
    }

    public MailAuthError(String message, LoginFailureCode code) {
        super(message);
        this.code = code;
    }
}
