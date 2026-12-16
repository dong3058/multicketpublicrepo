package com.yeogong.demo.holiday;

import com.yeogong.demo.holiday.port.HolidayPort;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;

/**
 * 휴일 판정. 토·일은 요일만 보고 바로 휴일로 판정하고(캐시·DB 안 탐), 그 외 법정공휴일은
 * L1(인메모리, Caffeine) → DB({@link HolidayRepository}) 순으로 조회한다. DB 적재는
 * {@link HolidaySyncScheduler}가 맡고 이 클래스는 읽기만 한다.
 */
@Component
public class PublicHolidayCalendar {

    private static final Duration L1_EXPIRE_AFTER_WRITE = Duration.ofHours(24);
    private static final long L1_MAX_SIZE = 3650;

    private static final HolidayInfo WEEKEND = new HolidayInfo(true, "주말");
    private static final HolidayInfo NOT_HOLIDAY = new HolidayInfo(false, null);

    private final HolidayPort holidayPort;
    private final LoadingCache<LocalDate, HolidayInfo> l1Cache;

    @Autowired
    public PublicHolidayCalendar(HolidayPort holidayPort) {
        this(holidayPort, Ticker.systemTicker(), L1_MAX_SIZE);
    }

    // 테스트가 시간 흐름(Ticker)과 최대 항목 수를 직접 제어할 수 있도록 열어둔 패키지 전용 생성자.
    PublicHolidayCalendar(HolidayPort holidayPort,
                          Ticker ticker, long maxSize) {
        this.holidayPort = holidayPort;
        this.l1Cache = Caffeine.newBuilder()
                .ticker(ticker)
                .expireAfterWrite(L1_EXPIRE_AFTER_WRITE)
                .maximumSize(maxSize)
                .build(this::lookup);
    }

    public HolidayInfo check(LocalDate date) {
        DayOfWeek dayOfWeek = date.getDayOfWeek();
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            return WEEKEND;
        }
        HolidayInfo info = l1Cache.get(date);
        return info != null ? info : NOT_HOLIDAY;
    }

    // holiday에는 공휴일인 날짜만 있어 행 없음이 "휴일 아님"과 "그 해 적재 전"을 둘 다 뜻한다. 그래서
    // 적재 완료 여부(holiday_year_sync)를 따로 봐서, 적재 전이면 null을 돌려줘(Caffeine이 캐싱하지 않음)
    // 적재가 끝난 뒤 바로 반영되게 하고, 적재 후라면 행 없음을 "휴일 아님"으로 캐싱한다.
    private HolidayInfo lookup(LocalDate date) {
        return holidayPort.findByHolidayDate(date)
                .map(holiday -> new HolidayInfo(true, holiday.getHolidayName()))
                .orElseGet(() -> holidayPort.existsBySyncYear(date.getYear()) ? NOT_HOLIDAY : null);
    }
}
