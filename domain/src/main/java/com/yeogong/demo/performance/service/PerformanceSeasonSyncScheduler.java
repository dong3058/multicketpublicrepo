package com.yeogong.demo.performance.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 매일 00:30, 시즌 경계를 넘은 공연의 비정규화 값(활성 시즌·시작일·종료일·최저가 등)을 다음 시즌으로 맞춘다.
 *
 * <p>공개 상세 조회도 불일치를 감지해 갱신하지만, 그것만으로는 부족하다 — 활성 시즌이 끝나면 공연 end_date가 지나
 * 목록·검색의 종료 필터에서 빠지고, 목록에 안 보이니 상세 조회도 일어나지 않아 다음 시즌이 있어도 영영 갱신되지 않을 수
 * 있다. 그래서 대상 조회는 가벼운 쿼리 하나로 하고, 공연마다 별도 트랜잭션({@link PerformanceSeasonService#refreshCurrentSeason})
 * 으로 처리해 한 건 실패가 나머지를 막지 않게 한다. 이미 맞은 공연은 쓰지 않으므로 여러 인스턴스가 같이 돌아도 안전하다.
 * 대상이 하루 소수라 파티셔닝 배치까지는 두지 않았다. 하루 한 번이라 활성 시즌이 낮에 끝난 오픈런은 그날 밤까지
 * 목록에서 빠질 수 있다(그 사이 공개 상세가 조회되면 바로 맞춰진다). 자정 정각 배치들(KOPIS·정산·자동완성)과
 * 겹치지 않게 30분에 돈다.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PerformanceSeasonSyncScheduler {

    private final PerformanceSeasonService performanceSeasonService;
    private final PerformanceDetailCacheService performanceDetailCacheService;

    @Scheduled(cron = "0 30 0 * * *")
    public void syncPastSeasonBoundary() {
        List<Long> performanceIds = performanceSeasonService.findPerformanceIdsPastSeasonBoundary(LocalDateTime.now());
        if (performanceIds.isEmpty()) return;

        int synced = 0;
        for (Long performanceId : performanceIds) {
            try {
                if (performanceSeasonService.refreshCurrentSeason(performanceId)) synced++;
            } catch (Exception e) {
                log.error("시즌 경계 동기화 실패 - performanceId: {}, error: {}", performanceId, e.getMessage(), e);
            }
        }
        // 이 인스턴스의 공개 상세 L1 캐시만 비운다 — 다른 인스턴스는 상세 조회 시 활성 시즌 불일치를 감지해 스스로 다시 채운다.
        performanceDetailCacheService.invalidateAll(performanceIds);
        log.info("시즌 경계 동기화 — 대상 {}건, 갱신 {}건", performanceIds.size(), synced);
    }
}
