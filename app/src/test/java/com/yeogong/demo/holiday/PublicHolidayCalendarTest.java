package com.yeogong.demo.holiday;

import com.yeogong.demo.holiday.port.HolidayPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PublicHolidayCalendar — 주말 로컬 판정, 공휴일 L1(Caffeine) → DB 조회")
class PublicHolidayCalendarTest {

    @Mock
    private HolidayPort holidayPort;

    private PublicHolidayCalendar calendar;

    @BeforeEach
    void setUp() {
        calendar = new PublicHolidayCalendar(holidayPort);
    }

    @Test
    @DisplayName("토·일은 캐시/DB를 거치지 않고 '주말' 휴일로 판정한다")
    void weekend_isHolidayWithoutTouchingDb() {
        HolidayInfo saturday = calendar.check(LocalDate.of(2026, 10, 3));
        HolidayInfo sunday = calendar.check(LocalDate.of(2026, 10, 4));

        assertThat(saturday).isEqualTo(new HolidayInfo(true, "주말"));
        assertThat(sunday).isEqualTo(new HolidayInfo(true, "주말"));
        verifyNoInteractions(holidayPort);
    }

    @Test
    @DisplayName("DB에 있는 공휴일은 이름과 함께 휴일로 판정하고, 같은 날짜 재조회는 DB를 다시 타지 않는다")
    void publicHoliday_isCachedAfterFirstLookup() {
        LocalDate date = LocalDate.of(2026, 5, 5);
        Holiday holiday = Holiday.builder().holidayDate(date).holidayName("어린이날").build();
        when(holidayPort.findByHolidayDate(date)).thenReturn(Optional.of(holiday));

        assertThat(calendar.check(date)).isEqualTo(new HolidayInfo(true, "어린이날"));
        assertThat(calendar.check(date)).isEqualTo(new HolidayInfo(true, "어린이날"));

        verify(holidayPort, times(1)).findByHolidayDate(date);
    }

    @Test
    @DisplayName("그 해 적재가 끝났는데 행이 없으면 휴일 아님으로 캐싱한다")
    void syncedYearWithoutRow_isNotHolidayAndCached() {
        LocalDate date = LocalDate.of(2026, 3, 10);
        when(holidayPort.findByHolidayDate(date)).thenReturn(Optional.empty());
        when(holidayPort.existsBySyncYear(2026)).thenReturn(true);

        assertThat(calendar.check(date).isHoliday()).isFalse();
        assertThat(calendar.check(date).isHoliday()).isFalse();

        verify(holidayPort, times(1)).findByHolidayDate(date);
    }

    @Test
    @DisplayName("그 해 적재 전이면 휴일 아님으로 응답하되 캐싱하지 않아 적재 후 바로 반영된다")
    void unsyncedYear_isNotCached() {
        LocalDate date = LocalDate.of(2027, 5, 5);
        when(holidayPort.findByHolidayDate(date)).thenReturn(Optional.empty());
        when(holidayPort.existsBySyncYear(2027)).thenReturn(false);

        assertThat(calendar.check(date).isHoliday()).isFalse();
        assertThat(calendar.check(date).isHoliday()).isFalse();

        verify(holidayPort, times(2)).findByHolidayDate(date);
    }
}
