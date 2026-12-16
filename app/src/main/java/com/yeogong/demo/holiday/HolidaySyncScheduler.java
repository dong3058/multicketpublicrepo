package com.yeogong.demo.holiday;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class HolidaySyncScheduler {

    private final HolidayApiClient holidayApiClient;
    private final HolidaySyncService holidaySyncService;

    // 배포 직후엔 다음 새벽 실행 전까지 올해 휴일이 비어 있으므로 기동 완료 시점에도 한 번 돌린다.
    // 공연 일정은 연말에 다음 해로 넘어가는 경우가 있어 내년분도 함께 시도한다(아직 공표 전이면 빈 응답이라 건너뛴다).
    // 다른 master 전용 스케줄러와 달리 휴일 적재는 dev에서도 켠다 — 비어 있으면 공연 예매 가능일 미리보기와
    // 정산 영업일 판정이 법정공휴일을 평일로 본다.
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 5 0 * * *")
    public void syncYears() {
        int thisYear = LocalDate.now().getYear();
        syncYear(thisYear);
        syncYear(thisYear + 1);
    }

    private void syncYear(int year) {
        if (holidaySyncService.isSynced(year)) {
            return;
        }
        try {
            Map<LocalDate, String> holidays = holidayApiClient.fetchHolidays(year);
            // 신정이 있어 공휴일 0건인 해는 없다 — 비어 있으면 공표 전이거나 응답 이상이므로 적재 완료로 남기지 않고 다음에 재시도한다.
            if (holidays.isEmpty()) {
                log.warn("[HolidaySync] {}년 공휴일이 비어 있어 적재하지 않음", year);
                return;
            }
            holidaySyncService.saveYear(year, holidays);
            log.info("[HolidaySync] {}년 공휴일 {}건 적재 완료", year, holidays.size());
        } catch (Exception e) {
            log.error("[HolidaySync] {}년 공휴일 적재 실패 — 다음 실행에서 재시도: {}", year, e.getMessage());
        }
    }
}
