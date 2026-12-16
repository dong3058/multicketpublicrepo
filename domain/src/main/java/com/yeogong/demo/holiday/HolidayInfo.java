package com.yeogong.demo.holiday;

/**
 * 날짜 하나의 휴일 판정 결과. holidayName은 휴일이 아니면 null이다(토·일은 "주말").
 */
public record HolidayInfo(boolean isHoliday, String holidayName) {
}
