package com.yeogong.demo.keyword;

import com.yeogong.demo.performance.overseas.port.OverseaPerformancePort;
import com.yeogong.demo.admin.port.SearchKeywordPort;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 공개 검색어 목록(GET 검색 키워드) L1(인메모리, Caffeine) 캐시 — 예전엔 Redis 해시({@code search:keywords})에
 * 담았지만, 유저별 데이터가 아니라 서버가 정한 소량 데이터라 인스턴스 로컬 캐시로 충분하다.
 *
 * <ul>
 *     <li>GENRE/FREE — DB의 활성 {@code SearchKeyword} (대학로는 GENRE의 DAEHAKRO)</li>
 *     <li>OVERSEA — 해외 공연 수 기준 상위 3개국 이름 + "etc"(예전 Redis 시절 야간 배치
 *     {@code AutoCompleteRedisService.syncOverseaCountryKeywords}가 덮어쓰던 값과 같은 규칙)</li>
 * </ul>
 *
 * <p>무효화: 관리자 검색어 수정은 {@link SearchKeywordChangedEvent}를 커밋 이후({@code AFTER_COMMIT}) 받아 비우고 —
 * 커밋 전에 비우면 그 사이 다른 요청이 커밋 전 DB 값으로 다시 채울 수 있다 — 해외 공연 데이터는 야간 자동완성
 * 배치({@code AutoCompleteRedisService.uploadAutoCompleteData})가 끝난 뒤 비운다. 인스턴스마다 캐시가 따로라
 * 다른 인스턴스의 수정은 {@link #EXPIRE_AFTER_WRITE}가 지나야 반영된다.</p>
 */
@Slf4j
@Service
public class SearchKeywordCacheService {

    private static final String ALL = "ALL";
    /** 다른 인스턴스에서 일어난 수정이 늦어도 이 시간 안에는 반영되도록 거는 상한. */
    static final Duration EXPIRE_AFTER_WRITE = Duration.ofMinutes(30);

    private final SearchKeywordPort searchKeywordPort;
    private final OverseaPerformancePort overseaPerformancePort;
    private final LoadingCache<String, Map<KeywordType, List<String>>> cache;

    public SearchKeywordCacheService(SearchKeywordPort searchKeywordPort,
                                     OverseaPerformancePort overseaPerformancePort) {
        this.searchKeywordPort = searchKeywordPort;
        this.overseaPerformancePort = overseaPerformancePort;
        this.cache = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfterWrite(EXPIRE_AFTER_WRITE)
                .build(key -> load());
    }

    static boolean isNonCollectedGenreKeyword(SearchKeyword keyword) {
        if (keyword.getKeywordType() != KeywordType.GENRE) {
            return false;
        }
        try {
            return CollectedGenrePolicy.isNonCollected(GenreType.valueOf(keyword.getKeyword()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public Map<KeywordType, List<String>> getAllKeywords() {
        return cache.get(ALL);
    }

    public void invalidate() {
        cache.invalidateAll();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSearchKeywordChanged(SearchKeywordChangedEvent event) {
        invalidate();
    }

    private Map<KeywordType, List<String>> load() {
        Map<KeywordType, List<String>> result = new EnumMap<>(KeywordType.class);
        for (SearchKeyword keyword : searchKeywordPort.findAllByDeletedFalse()) {
            if (keyword.getKeywordType() == KeywordType.OVERSEA) {
                continue;
            }
            // 마이그레이션 전에 남아 있거나 관리자가 되살린 비수집 장르 검색어도 응답에서는 가린다.
            if (isNonCollectedGenreKeyword(keyword)) {
                continue;
            }
            result.computeIfAbsent(keyword.getKeywordType(), type -> new ArrayList<>()).add(keyword.getKeyword());
        }

        List<String> oversea = new ArrayList<>(overseaPerformancePort.findTop3CountriesByCount().stream()
                .map(CountryCode::getCountryName)
                .toList());
        oversea.add(CountryCode.ETC.getCountryName());
        result.put(KeywordType.OVERSEA, oversea);

        result.replaceAll((type, list) -> List.copyOf(list));
        log.info("검색어 L1 캐시 로드: {}", result);
        return Collections.unmodifiableMap(result);
    }
}
