package com.yeogong.demo.alarm;

/** 알림의 출처가 되는 원본 데이터 종류. {@code AlarmHistory.sourceId}가 어느 테이블의 id인지 정한다. */
public enum AlarmSourceType {
    /** orders.order_id — 결제 성공·실패·취소 알림 */
    ORDER,
    /** performance_notice.id — 창작자 공연 공지 알림 */
    PERFORMANCE_NOTICE
}
