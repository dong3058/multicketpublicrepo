package com.yeogong.demo.exception;

/**
 * 로그인 상태 비밀번호 변경(PATCH /api/member/password)에서 현재 비밀번호를 연속으로 틀려 요청한 기기를
 * 로그아웃시킨 경우 — 401 + data "PASSWORD_CHANGE_ATTEMPTS_EXCEEDED"로 응답한다. 계정 동결은 하지 않는다.
 */
public class PasswordChangeLockedException extends RuntimeException {

    public PasswordChangeLockedException(String message) {
        super(message);
    }
}
