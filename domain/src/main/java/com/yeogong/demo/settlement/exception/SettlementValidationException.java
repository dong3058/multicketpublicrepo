package com.yeogong.demo.settlement.exception;

/** 정산 요청 자체가 성립할 수 없는 클라이언트 입력 오류(회차 미종료, 금액 불일치, 중복 요청 등) — 400으로 처리된다. */
public class SettlementValidationException extends IllegalArgumentException {

    public SettlementValidationException(String message) {
        super(message);
    }
}
