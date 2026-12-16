package com.yeogong.demo.performance.dto.request;

import java.time.LocalTime;

/**
 * 요일별 시각 스케줄 항목의 공통 모양 — 요일 bitmask(MON=1~SUN=64)와 그 요일의 시각.
 * 회차 후보 미리보기용 {@link EnableDatePreviewScheduleRequest}가 구현하고,
 * {@link com.yeogong.demo.performance.WeekdayDateCalculator}가 이 인터페이스로 받는다.
 */
public interface WeekdaySchedule {

    Integer getDayMask();

    LocalTime getTime();
}
