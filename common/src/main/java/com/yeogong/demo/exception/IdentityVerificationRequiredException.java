package com.yeogong.demo.exception;

/**
 * 본인인증을 거치지 않았거나 인증 결과에 생년월일이 없어 연령 제한 공연의 구매 자격을 확인할 수 없을 때
 * 던진다 — 428로 처리돼 클라이언트가 JwtAuthFilter의 본인인증 게이트와 같은 방식으로 본인인증 화면에 보낼 수 있다.
 */
public class IdentityVerificationRequiredException extends RuntimeException {

    public IdentityVerificationRequiredException(String message) {
        super(message);
    }
}
