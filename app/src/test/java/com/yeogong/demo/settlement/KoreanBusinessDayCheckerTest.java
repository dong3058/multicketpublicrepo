package com.yeogong.demo.settlement;

import com.yeogong.demo.holiday.HolidayInfo;
import com.yeogong.demo.holiday.PublicHolidayCalendar;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("KoreanBusinessDayChecker — 주말/노동절/공공데이터포털 공휴일 기준 영업일 판정")
class KoreanBusinessDayCheckerTest {

    @Mock
    private PublicHolidayCalendar publicHolidayCalendar;

    @InjectMocks
    private KoreanBusinessDayChecker businessDayChecker;

    @Test
    @DisplayName("토요일/일요일은 휴일 캘린더를 묻지 않고 곧바로 비영업일로 판정한다")
    void weekend_isNonBusinessDayWithoutCallingApi() {
        assertThat(businessDayChecker.isBusinessDay(LocalDate.of(2026, 3, 7))).isFalse(); // 토
        assertThat(businessDayChecker.isBusinessDay(LocalDate.of(2026, 3, 8))).isFalse(); // 일

        verifyNoInteractions(publicHolidayCalendar);
    }

    @Test
    @DisplayName("노동절(5/1)은 캘린더가 공휴일이 아니라고 판정해도 비영업일로 판정한다")
    void laborDay_isNonBusinessDayEvenIfApiSaysOtherwise() {
        LocalDate laborDay = LocalDate.of(2026, 5, 1);

        boolean result = businessDayChecker.isBusinessDay(laborDay);

        assertThat(result).isFalse();
        verifyNoInteractions(publicHolidayCalendar);
    }

    @Test
    @DisplayName("평일이면서 노동절이 아니면 PublicHolidayCalendar의 판정을 그대로 따른다")
    void weekdayNotLaborDay_delegatesToPublicHolidayCalendar() {
        LocalDate childrensDay = LocalDate.of(2026, 5, 5); // 화요일
        when(publicHolidayCalendar.check(childrensDay)).thenReturn(new HolidayInfo(true, "어린이날"));

        assertThat(businessDayChecker.isBusinessDay(childrensDay)).isFalse();
    }

    @Test
    @DisplayName("평일이고 공휴일도 아니면 영업일로 판정한다")
    void ordinaryWeekday_isBusinessDay() {
        LocalDate ordinaryTuesday = LocalDate.of(2026, 3, 10);
        when(publicHolidayCalendar.check(ordinaryTuesday)).thenReturn(new HolidayInfo(false, null));

        assertThat(businessDayChecker.isBusinessDay(ordinaryTuesday)).isTrue();
    }
}
