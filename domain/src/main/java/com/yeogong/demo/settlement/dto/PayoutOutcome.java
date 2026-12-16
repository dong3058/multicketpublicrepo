package com.yeogong.demo.settlement.dto;

/**
 * 이니시스 지급요청 응답을 도메인 판단 단위로 옮긴 것. 통신 자체가 실패해 접수 여부를 모르는 경우는 이 값이
 * 아니라 예외({@code PlatformTransferException})로 전달된다.
 */
public record PayoutOutcome(Type type, String code, String message) {

    public enum Type {
        /** 정상 접수(SB01). */
        ACCEPTED,
        /** 같은 X-Request-ID로 이미 접수된 요청(EH06) — 원래 요청의 결과는 송금결과 조회로 확인한다. */
        DUPLICATE,
        /** 이니시스가 요청을 명확히 거절(그 외 code) — 접수되지 않았으므로 새 차수로 다시 요청할 수 있다. */
        REJECTED
    }

    public static PayoutOutcome accepted(String code) {
        return new PayoutOutcome(Type.ACCEPTED, code, null);
    }

    public static PayoutOutcome duplicate(String code) {
        return new PayoutOutcome(Type.DUPLICATE, code, null);
    }

    public static PayoutOutcome rejected(String code, String message) {
        return new PayoutOutcome(Type.REJECTED, code, message);
    }
}
