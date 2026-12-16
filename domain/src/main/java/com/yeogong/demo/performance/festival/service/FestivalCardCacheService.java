package com.yeogong.demo.performance.festival.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import com.yeogong.demo.performance.festival.dto.FestivalCardResponse;
import com.yeogong.demo.performance.festival.port.FestivalGroupPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * 연극제·축제 탭 목록 L1(인메모리, Caffeine) 캐시. 노출 조건이 "마지막 종료일 >= 오늘(자정 기준)"이라 같은 날에는
 * 대상이 바뀌지 않으므로, 날짜를 키로 그날 노출할 카드 전체를 한 번만 읽어 둔다. 카드 수가 많지 않아 목록은 한 번에 내려준다.
 *
 * <p>날짜가 바뀌면 새 키라 자정 이후 첫 조회가 다시 읽는다. 카드가 바뀌는 매일 묶음 재계산·관리자 숨기기/합치기는
 * 커밋 뒤 outbox(FESTIVAL_CARD_CACHE_EVICT)로 {@link #invalidateAll()}을 부른다. 앱 인스턴스마다 캐시가 따로라
 * 무효화가 닿지 않는 인스턴스도 {@link #EXPIRE_AFTER_WRITE} 안에 최신 상태로 맞춰진다.</p>
 */
@Service
public class FestivalCardCacheService {

    static final Duration EXPIRE_AFTER_WRITE = Duration.ofMinutes(10);
    /** 오늘 키 하나면 되지만, 자정 직후 어제 키가 만료 전까지 남을 수 있어 2개까지 둔다. */
    private static final long MAX_DAYS = 2;

    final LoadingCache<LocalDate, List<FestivalCardResponse>> cache;

    @Autowired
    public FestivalCardCacheService(FestivalGroupPort festivalGroupPort) {
        this(festivalGroupPort, Ticker.systemTicker());
    }

    FestivalCardCacheService(FestivalGroupPort festivalGroupPort, Ticker ticker) {
        this.cache = Caffeine.newBuilder()
                .ticker(ticker)
                .expireAfterWrite(EXPIRE_AFTER_WRITE)
                .maximumSize(MAX_DAYS)
                .build(today -> festivalGroupPort.findVisibleGroups(today).stream()
                        .map(FestivalCardResponse::from)
                        .toList());
    }

    /** {@code today}에 노출할 카드 전체(시작일 순). */
    public List<FestivalCardResponse> get(LocalDate today) {
        return cache.get(today);
    }

    public void invalidateAll() {
        cache.invalidateAll();
    }
}
