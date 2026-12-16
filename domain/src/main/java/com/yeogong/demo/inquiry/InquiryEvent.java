package com.yeogong.demo.inquiry;

/**
 * {@link InquiryStatus} 상태 전이를 일으키는 이벤트. 둘 다 PENDING에서만 출발하고 종료 상태로 간다 —
 * IN_PROGRESS 같은 중간 상태는 실제로 쓰인 적이 없어 두지 않았다.
 */
public enum InquiryEvent {
    /** PENDING → COMPLETED : 승인/정상 처리 */
    COMPLETE,
    /** PENDING → REJECTED : 반려. MEMBER_STATUS 유형이면 대상 회원 row를 함께 삭제한다. */
    REJECT
}
