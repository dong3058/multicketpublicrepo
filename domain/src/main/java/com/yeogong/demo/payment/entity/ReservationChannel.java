package com.yeogong.demo.payment.entity;

import com.yeogong.demo.userlog.domain.DeviceType;
import lombok.Getter;

/**
 * 예매 경로 — KOPIS ticketList의 예매/취소방식({@code ntssMthdCode}/{@code ntssMthdNm}, 운영정책
 * [붙임 2] A-19/A-20) 코드 체계를 그대로 보유한다. 현장/전화 판매 채널은 이 앱에 없어 웹/모바일만 둔다.
 */
@Getter
public enum ReservationChannel {
    WEB("01", "웹"),
    MOBILE("02", "모바일");

    private final String kopisCode;
    private final String koreanName;

    ReservationChannel(String kopisCode, String koreanName) {
        this.kopisCode = kopisCode;
        this.koreanName = koreanName;
    }

    /** DeviceTypeResolver(User-Agent 판별) 결과 → 예매 경로. IOS/ANDROID는 모바일, 그 외는 웹. */
    public static ReservationChannel from(DeviceType deviceType) {
        return deviceType == DeviceType.IOS || deviceType == DeviceType.ANDROID ? MOBILE : WEB;
    }
}
