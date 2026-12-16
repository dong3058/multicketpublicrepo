package com.yeogong.demo.payment.exception;

/**
 * KG이니시스 AML "정보등록"(POST /rest/api/openmall/upsert) 호출 실패 시 던져진다 — HTTP 통신 자체의
 * 실패(네트워크/타임아웃/4xx·5xx)와, 통신은 성공했지만 응답 {@code code}가 정상처리가 아닌 경우를 모두 포함한다.
 * 응답을 받은 경우에만 {@link #resultCode()}가 채워진다 — 통신 실패면 null이다.
 */
public class IniAmlApiException extends RuntimeException {

    private final String resultCode;

    public IniAmlApiException(String message) {
        this(message, (String) null);
    }

    public IniAmlApiException(String message, String resultCode) {
        super(message);
        this.resultCode = resultCode;
    }

    public IniAmlApiException(String message, Throwable cause) {
        super(message, cause);
        this.resultCode = null;
    }

    /** 이니시스 응답 code — 응답을 받지 못한 통신 실패면 null. */
    public String resultCode() {
        return resultCode;
    }
}
