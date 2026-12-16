package com.yeogong.demo.exception;

import lombok.Getter;

/**
 * 탈퇴 제한 사유가 있는 회원의 탈퇴 요청. 응답 data에 막힌 사유와 탈퇴 가능일을 그대로 싣는다.
 *
 * <p>common 모듈은 도메인 타입을 볼 수 없어 {@code eligibility}를 {@code Object}로 받는다 — 실제 값은
 * 도메인의 {@code WithdrawalEligibilityResponse}이고, {@link GlobalExceptionHandler}가 그대로 직렬화한다.</p>
 */
@Getter
public class WithdrawalNotAllowedException extends RuntimeException {

    private final Object eligibility;

    public WithdrawalNotAllowedException(String message, Object eligibility) {
        super(message);
        this.eligibility = eligibility;
    }
}
