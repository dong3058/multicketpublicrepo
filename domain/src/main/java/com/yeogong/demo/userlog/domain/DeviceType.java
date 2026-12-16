package com.yeogong.demo.userlog.domain;

public enum DeviceType {
    IOS, ANDROID, WEB,
    // task.md(공지 관련) — Notice의 대상 플랫폼(targetPlatforms)을 표현할 때만 쓰는 값. 실제 요청 하나의
    // 기기 종류를 나타내는 값이 아니라 "전체 대상"이라는 타겟팅 의미라서, DeviceTypeResolver.resolve()가
    // 실제 요청을 이 값으로 판별해 반환하는 일은 없다(WEB/IOS/ANDROID 셋 중 하나만 반환).
    ALL
}
