package com.yeogong.demo.kopisrest.entity;

import lombok.Getter;

/** kopisrest 전송 데이터 종류 — PDF의 {@code gubun} 코드(3.1절 JSON Schema)를 그대로 보유한다. */
@Getter
public enum KopisOutboundGubun {
    TICKET_LIST("01"),
    DAILY_SUM("02"),
    MONTHLY_SUM("04");

    private final String code;

    KopisOutboundGubun(String code) {
        this.code = code;
    }
}
