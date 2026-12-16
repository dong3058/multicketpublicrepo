package com.yeogong.demo.exception;

/**
 * 비밀번호 재설정 인증을 한도(5회) 넘게 실패해 계정이 동결됐을 때 던진다 — 로그인 5회 실패 동결과 같은 423으로 처리된다.
 */
public class AccountFrozenException extends RuntimeException {

    public AccountFrozenException(String message) {
        super(message);
    }
}
