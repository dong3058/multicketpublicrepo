package com.yeogong.demo.settlement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementDateCalculator — 마지막 회차 종료일 기준 영업일 7일째 계산")
class SettlementDateCalculatorTest {

    @Mock
    private KoreanBusinessDayChecker businessDayChecker;

    @InjectMocks
    private SettlementDateCalculator settlementDateCalculator;

    @Test
    @DisplayName("비영업일이 전혀 끼지 않으면 다음날부터 영업일 7일째(달력상 7일 후)를 반환한다")
    void noNonBusinessDaysInRange_returnsSeventhCalendarDay() {
        when(businessDayChecker.isBusinessDay(any())).thenReturn(true);
        LocalDate lastRoundDate = LocalDate.of(2026, 6, 8); // 월요일

        LocalDate result = settlementDateCalculator.calculateSettlementDate(lastRoundDate);

        assertThat(result).isEqualTo(LocalDate.of(2026, 6, 15));
    }

    @Test
    @DisplayName("시작일 자체가 영업일이면 1일째로 카운트한다")
    void startDateItselfIsBusinessDay_countsAsDayOne() {
        when(businessDayChecker.isBusinessDay(any())).thenReturn(true);
        LocalDate lastRoundDate = LocalDate.of(2026, 3, 4); // 다음날 3/5부터 카운트

        LocalDate result = settlementDateCalculator.calculateSettlementDate(lastRoundDate);

        assertThat(result).isEqualTo(LocalDate.of(2026, 3, 11));
    }

    @Test
    @DisplayName("영업일이 아닌 날은 건너뛰고 가장 빠른 영업일 7일째를 반환한다")
    void nonBusinessDaysInBetween_skipsToNextBusinessDay() {
        // 3/6~3/8을 비영업일(주말 등)로 만들어 그만큼 뒤로 밀리는지 확인한다.
        Set<LocalDate> nonBusinessDays = Set.of(
                LocalDate.of(2026, 3, 7), LocalDate.of(2026, 3, 8));
        when(businessDayChecker.isBusinessDay(any()))
                .thenAnswer(invocation -> !nonBusinessDays.contains(invocation.getArgument(0, LocalDate.class)));
        LocalDate lastRoundDate = LocalDate.of(2026, 3, 5); // 다음날 3/6부터 카운트

        LocalDate result = settlementDateCalculator.calculateSettlementDate(lastRoundDate);

        // 3/6(1) 3/7(skip) 3/8(skip) 3/9(2) 3/10(3) 3/11(4) 3/12(5) 3/13(6) 3/14(7)
        assertThat(result).isEqualTo(LocalDate.of(2026, 3, 14));
    }

    @Test
    @DisplayName("영업일 판정을 KoreanBusinessDayChecker에 매일 위임한다 — 직접 요일/공휴일을 계산하지 않는다")
    void delegatesEveryDayToBusinessDayChecker() {
        when(businessDayChecker.isBusinessDay(any())).thenReturn(true);
        LocalDate lastRoundDate = LocalDate.of(2026, 3, 4);

        settlementDateCalculator.calculateSettlementDate(lastRoundDate);

        org.mockito.Mockito.verify(businessDayChecker,
                        org.mockito.Mockito.times(SettlementDateCalculator.SETTLEMENT_BUSINESS_DAYS))
                .isBusinessDay(any());
    }
}
