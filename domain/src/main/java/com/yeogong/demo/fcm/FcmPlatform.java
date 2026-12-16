package com.yeogong.demo.fcm;

import com.yeogong.demo.userlog.domain.DeviceType;

public enum FcmPlatform {
    ANDROID, IOS, WEB;

    // FcmToken 등록 시점의 os 판별은 클라이언트 자기신고가 아니라 DeviceTypeResolver(User-Agent 기반)를
    // 그대로 재사용한다 — Redis refresh 세션의 os+memberId 구분과 동일한 값을 쓰기 위함. 두 enum의
    // 상수 이름이 완전히 일치하므로 이름 기반으로 단순 변환한다.
    public static FcmPlatform from(DeviceType deviceType) {
        return FcmPlatform.valueOf(deviceType.name());
    }
}
