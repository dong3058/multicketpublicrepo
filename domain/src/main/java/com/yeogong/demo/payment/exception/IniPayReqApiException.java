package com.yeogong.demo.payment.exception;

/**
 * KG이니시스 AML "지급요청"(POST /rest/api/openmall/payreq) 호출 실패 시 던져진다 — HTTP 통신 자체의
 * 실패(네트워크/타임아웃/4xx·5xx)와, 통신은 성공했지만 응답 {@code code}가 "SB01"(정상처리)이 아닌
 * 경우를 모두 포함한다({@link IniAmlApiException}과 동일한 설계 원칙).
 */
public class IniPayReqApiException extends RuntimeException {

    public IniPayReqApiException(String message) {
        super(message);
    }

    public IniPayReqApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
