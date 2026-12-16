package com.yeogong.demo.settlement;

import com.yeogong.demo.holiday.PublicHolidayCalendar;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;

/**
 * 한국 영업일 판정 — {@link SettlementDateCalculator}의 정산 예정일 계산에서만 쓰인다.
 *
 * <p>주말과 노동절(5/1)은 고정으로 비영업일 처리한다. 노동절은 근로기준법상 유급휴일이라 은행권이
 * 실제로 휴무하지만, {@link PublicHolidayCalendar}가 다루는 공공데이터포털 특일 정보는 관공서 공휴일
 * 규정(대통령령) 기준이라 노동절을 포함하지 않는다 — 그래서 이 클래스가 별도로 하드코딩한다. 그 외
 * 설날/추석/대체공휴일/임시공휴일 등 나머지 공휴일 판정은 전부 {@link PublicHolidayCalendar}에 위임한다.</p>
 */
@Component
@RequiredArgsConstructor
public class KoreanBusinessDayChecker {

    private static final MonthDay LABOR_DAY = MonthDay.of(5, 1);

    private final PublicHolidayCalendar publicHolidayCalendar;

    public boolean isBusinessDay(LocalDate date) {
        DayOfWeek dayOfWeek = date.getDayOfWeek();
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            return false;
        }
        if (MonthDay.from(date).equals(LABOR_DAY)) {
            return false;
        }
        return !publicHolidayCalendar.check(date).isHoliday();
    }
}
