package com.yeogong.demo.notice;

public enum NoticeType {
    CANCEL_REFUND_FREE,
    CANCEL_REFUND_PAID,
    SETTLEMENT_GUIDE,
    // task.md(공지 관련) — 클라이언트가 폴링으로 조회하는 긴급성 공지. NoticeService.URGENT_POLL_TYPES 참고.
    APP_UPDATE,
    URGENT,
    // task.md(공지 관련 추가 지시 5번) — 서버 점검. Notice.maintenanceStartDate(점검 시작)~expireDate
    // (점검 종료)와 targetPlatforms(대상 플랫폼)를 그대로 재사용해 이 타입 하나로 점검 시간표를 표현한다
    // (예전에는 별도 Maintenance 엔티티로 1:1 매핑했으나 Notice에 통합됨 — MaintenanceCacheService가
    // 이 타입의 Notice를 조회해 MaintenanceFilter에 내준다).
    MAINTENANCE
}
