package com.yeogong.demo.exception;

import lombok.Getter;

/**
 * 구매 자격 미달을 클라이언트가 사유별로 구분해야 할 때 던진다 — 400으로 처리되며 응답 data에 {@link #code}가
 * 실린다. 지금은 19세 공연 연령 미달(AGE_RESTRICTED, 회원 유형 무관)에만 쓴다 — 본인인증 없음은 관객도 본인인증을 할 수
 * 있게 되면서 창작자와 같은 428(IDENTITY_VERIFICATION_REQUIRED)로 합쳤다.
 */
@Getter
public class PurchaseEligibilityException extends RuntimeException {

    public static final String AGE_RESTRICTED = "AGE_RESTRICTED";

    private final String code;

    public PurchaseEligibilityException(String code, String message) {
        super(message);
        this.code = code;
    }
}
