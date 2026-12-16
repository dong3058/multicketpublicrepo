package com.yeogong.demo.appversion;

// task.md 5~6번 — 버전 관리 대상 플랫폼. 스토어 심사 주기가 플랫폼마다 달라 버전이 서로 어긋날 수
// 있어 웹은 대상이 아니고(배포 즉시 반영되어 "버전"이라는 개념 자체가 없음) 네이티브 앱만 관리한다.
public enum AppPlatform {
    IOS, ANDROID
}
