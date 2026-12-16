package com.yeogong.demo.notice;

// task.md 2번 — APP_UPDATE 타입 공고에만 적용되는 업데이트 강제/권장 플래그. 관리자가 등록 시점에
// 지정한다(그 외 타입의 공고에는 값을 채울 수 없음 — NoticeService의 검증 로직 참고).
public enum NoticeUpdatePolicy {
    RECOMMENDED, // 권장 업데이트 — 클라이언트가 무시하고 앱을 계속 쓸 수 있음
    FORCED       // 강제 업데이트 — 클라이언트가 업데이트 전까지 앱 사용을 막아야 함
}
