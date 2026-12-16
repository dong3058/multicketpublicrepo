package com.yeogong.demo.performance;

import com.yeogong.demo.performance.dto.request.WeekdaySchedule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

// 요일·시각 패턴으로 회차 후보를 계산한다. 등록 전 미리보기(EnableDatePreviewService)에서 쓰며,
// 클라이언트가 결과에서 회차를 골라 enableDates로 보낸다.
public class WeekdayDateCalculator {

    // from~to(둘 다 포함) 구간의 회차 일시를 일시 오름차순으로 반환한다.
    // 같은 (요일, 시각)이 중복 입력돼도 한 번만 나온다.
    public static List<LocalDateTime> calculateInRange(List<? extends WeekdaySchedule> schedules,
                                                        LocalDate from, LocalDate to) {
        if (schedules == null || schedules.isEmpty()) return new ArrayList<>();
        return from.datesUntil(to.plusDays(1))
                .flatMap(d -> schedules.stream()
                        .filter(s -> (s.getDayMask() & bit(d.getDayOfWeek())) != 0)
                        .map(s -> d.atTime(s.getTime())))
                .distinct()
                .sorted()
                .toList();
    }

    private static int bit(DayOfWeek dow) {
        return switch (dow) {
            case MONDAY -> 1;
            case TUESDAY -> 2;
            case WEDNESDAY -> 4;
            case THURSDAY -> 8;
            case FRIDAY -> 16;
            case SATURDAY -> 32;
            case SUNDAY -> 64;
        };
    }
}
