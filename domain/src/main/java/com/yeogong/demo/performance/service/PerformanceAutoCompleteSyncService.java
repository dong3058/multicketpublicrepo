package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.port.AutoCompleteIndex;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * {@code PERFORMANCE_AUTOCOMPLETE_SYNC} outbox 이벤트 소비 — 커밋된 공연 상태를 다시 읽어 자동완성 Redis
 * 문서를 맞춘다. 공연이 없거나 삭제됐으면 제거하고, 아니면 현재 제목·공연장으로 upsert한다.
 */
@Service
@RequiredArgsConstructor
public class PerformanceAutoCompleteSyncService {

    private final PerformancePort performancePort;
    private final AutoCompleteIndex autoCompleteRedisService;

    public void sync(Long performanceId) {
        String id = String.valueOf(performanceId);
        Performance performance = performancePort.findById(performanceId).orElse(null);
        if (performance == null || performance.isDeleted()) {
            autoCompleteRedisService.remove(id, PerformanceType.PERFORMANCE);
            return;
        }
        autoCompleteRedisService.upsert(id, performance.getTitle(), performance.getVenue_name(), PerformanceType.PERFORMANCE);
    }
}
