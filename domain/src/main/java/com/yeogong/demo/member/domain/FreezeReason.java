package com.yeogong.demo.member.domain;

/**
 * 회원이 마지막으로 동결(FROZEN)된 사유. 사용자에게 보이는 문구는 사유와 무관하게 하나로 통일하고, 이 값은
 * 관리자·CS 확인용으로만 남긴다({@code Member.lastFrozenReason}).
 */
public enum FreezeReason {
    /** 로그인 비밀번호 연속 실패 — {@code LoginFilter}가 자동 동결. */
    LOGIN_FAILURE,
    /** 비밀번호 재설정 인증코드 연속 실패 — {@code MailService.checkAuthCodeForPasswordReset}가 자동 동결. */
    PASSWORD_RESET_FAILURE,
    /** 관리자 회원 상태 변경 또는 MEMBER_STATUS 문의 처리로 동결. */
    ADMIN
}
