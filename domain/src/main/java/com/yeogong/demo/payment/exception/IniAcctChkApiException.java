package com.yeogong.demo.payment.exception;

/**
 * KG이니시스 계좌인증서비스(acctchk, https://manual.inicis.com/sa/acctchk.html) 연동 실패 시 던져진다 —
 * STEP3(결과조회 요청) HTTP 통신 자체의 실패(네트워크/타임아웃/4xx·5xx), STEP2에서 받은 authReqUrl이
 * 이니시스가 제공한 도메인이 아닌 경우(SSRF 방지 검증 실패), STEP4 응답 resultCode가 성공("0000")이
 * 아닌 경우를 모두 포함한다.
 */
public class IniAcctChkApiException extends RuntimeException {

    public IniAcctChkApiException(String message) {
        super(message);
    }

    public IniAcctChkApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
