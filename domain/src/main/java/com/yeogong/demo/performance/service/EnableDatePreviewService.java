package com.yeogong.demo.performance.service;

import com.yeogong.demo.holiday.HolidayInfo;
import com.yeogong.demo.holiday.PublicHolidayCalendar;
import com.yeogong.demo.performance.WeekdayDateCalculator;
import com.yeogong.demo.performance.dto.request.EnableDatePreviewRequest;
import com.yeogong.demo.performance.dto.response.EnableDatePreviewItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

// 공연 등록 전에 "이 기간·요일·시각이면 어떤 회차가 생기는가"를 계산해 돌려준다. 아무것도 저장하지
// 않는다 — 클라이언트가 이 목록에서 등록할 enableDate만 골라 기존 등록 프로세스로 보낸다.
@Service
@RequiredArgsConstructor
public class EnableDatePreviewService {

    private static final long MAX_RANGE_DAYS = 366;

    private final PublicHolidayCalendar publicHolidayCalendar;

    public List<EnableDatePreviewItem> preview(EnableDatePreviewRequest request) {
        LocalDate from = request.getStartDate();
        LocalDate to = request.getEndDate();
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("종료일은 시작일보다 앞일 수 없습니다.");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("조회 기간은 최대 " + MAX_RANGE_DAYS + "일입니다.");
        }

        return WeekdayDateCalculator.calculateInRange(request.getSchedules(), from, to).stream()
                .map(enableDate -> {
                    HolidayInfo info = publicHolidayCalendar.check(enableDate.toLocalDate());
                    return new EnableDatePreviewItem(enableDate, info.isHoliday(), info.holidayName());
                })
                .toList();
    }
}
