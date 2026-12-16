package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.yeogong.demo.performance.dto.reponse.MainBannerPerformanceDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 메인 배너 공연 목록 L1(인메모리, Caffeine) 캐시. 회원과 무관하게 모든 요청이 같은 목록을 받으므로 키 하나에
 * 결과 전체를 담아 두고 재사용한다.
 *
 * <p>선정 규칙: 아직 예매가 열리지 않은 국내 공연을 예매 오픈 시점(ticketOpenDate)이 이른 순으로 고르되,
 * 창작자가 직접 등록한 공연을 먼저 채우고 {@link #BANNER_SIZE}에 못 미치면 남은 자리만 KOPIS 수집 공연으로
 * 채운다.</p>
 *
 * <p>무효화는 따로 하지 않고 {@link #EXPIRE_AFTER_WRITE}로만 갱신한다 — 배너는 몇 분 늦게 반영돼도 문제가
 * 없고, 공연 등록/수정/삭제마다 이벤트를 거는 비용이 더 크다. 그 사이 예매가 열린 공연이 잠시 남아 있을 수
 * 있지만 다음 갱신 때 빠진다. 인스턴스마다 캐시가 따로라 인스턴스 간 결과도 이 시간 안에서만 어긋난다.</p>
 */
@Slf4j
@Service
public class MainBannerCacheService {

    static final int BANNER_SIZE = 5;
    static final Duration EXPIRE_AFTER_WRITE = Duration.ofMinutes(10);
    private static final String ALL = "ALL";

    private final PerformancePort performancePort;
    private final LoadingCache<String, List<MainBannerPerformanceDto>> cache;

    public MainBannerCacheService(PerformancePort performancePort) {
        this.performancePort = performancePort;
        this.cache = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfterWrite(EXPIRE_AFTER_WRITE)
                .build(key -> load());
    }

    public List<MainBannerPerformanceDto> getMainBannerPerformances() {
        return cache.get(ALL);
    }

    public void invalidate() {
        cache.invalidateAll();
    }

    private List<MainBannerPerformanceDto> load() {
        LocalDateTime now = LocalDateTime.now();
        List<MainBannerPerformanceDto> result =
                new ArrayList<>(performancePort.findMainBannerCandidates(true, now, BANNER_SIZE));
        int remaining = BANNER_SIZE - result.size();
        if (remaining > 0) {
            result.addAll(performancePort.findMainBannerCandidates(false, now, remaining));
        }
        log.info("메인 배너 L1 캐시 로드: {}건", result.size());
        return List.copyOf(result);
    }
}
