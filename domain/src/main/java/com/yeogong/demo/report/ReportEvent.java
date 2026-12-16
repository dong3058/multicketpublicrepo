package com.yeogong.demo.report;

/**
 * {@link ReportStatus} 전이를 일으키는 처리 이벤트. {@link com.yeogong.demo.inquiry.InquiryEvent}와
 * 동일하게 둘 다 PENDING에서만 출발하고 종료 상태로 간다 — 중간 상태는 두지 않는다.
 */
public enum ReportEvent {
    /** PENDING → COMPLETED : 신고 내용 확인 후 조치 완료 */
    COMPLETE,
    /** PENDING → REJECTED : 신고 반려 (근거 부족 등) */
    REJECT
}
