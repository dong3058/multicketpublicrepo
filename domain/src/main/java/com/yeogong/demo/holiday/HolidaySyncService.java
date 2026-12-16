package com.yeogong.demo.holiday;

import com.yeogong.demo.holiday.port.HolidayPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.Year;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class HolidaySyncService {

    private final HolidayPort holidayPort;

    @Transactional(readOnly = true)
    public boolean isSynced(int year) {
        return holidayPort.existsBySyncYear(year);
    }

    // 그 해 공휴일 날짜만 holiday에 넣고 적재 완료(holiday_year_sync)를 같은 트랜잭션에 남긴다.
    // 이미 있는 날짜는 건너뛰어 유니크 제약에 걸리지 않게 한다.
    @Transactional
    public void saveYear(int year, Map<LocalDate, String> holidays) {
        LocalDate start = Year.of(year).atDay(1);
        LocalDate end = Year.of(year).atDay(Year.of(year).length());

        Set<LocalDate> existing = holidayPort.findByHolidayDateBetweenOrderByHolidayDateAsc(start, end).stream()
                .map(Holiday::getHolidayDate)
                .collect(Collectors.toSet());

        List<Holiday> rows = holidays.entrySet().stream()
                .filter(entry -> !existing.contains(entry.getKey()))
                .map(entry -> Holiday.builder()
                        .holidayDate(entry.getKey())
                        .holidayName(entry.getValue())
                        .build())
                .toList();

        holidayPort.saveAll(rows);
        holidayPort.save(HolidayYearSync.of(year));
    }
}
