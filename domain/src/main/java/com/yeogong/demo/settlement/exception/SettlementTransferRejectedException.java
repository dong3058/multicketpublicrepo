package com.yeogong.demo.settlement.exception;

/** 이니시스가 지급요청을 거절함(접수 코드가 아님) — 메시지 소비측에서 재시도 없이 DLQ로 보내 정산을 FAILED로 남기는 데 쓴다. */
public class SettlementTransferRejectedException extends RuntimeException {

    public SettlementTransferRejectedException(String message) {
        super(message);
    }
}
