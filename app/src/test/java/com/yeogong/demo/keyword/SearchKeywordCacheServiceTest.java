package com.yeogong.demo.keyword;

import com.yeogong.demo.performance.overseas.port.OverseaPerformancePort;
import com.yeogong.demo.admin.port.SearchKeywordPort;
import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SearchKeywordCacheService} — DB 검색어 + 계산된 OVERSEA(상위 3개국 + etc)로 L1 캐시를 채우고,
 * 같은 값을 재조회 없이 돌려주며, 무효화 후에는 다시 채우는지 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class SearchKeywordCacheServiceTest {

    @Mock private SearchKeywordPort searchKeywordPort;
    @Mock private OverseaPerformancePort overseaPerformancePort;

    private SearchKeywordCacheService searchKeywordCacheService;

    @BeforeEach
    void setUp() {
        searchKeywordCacheService = new SearchKeywordCacheService(searchKeywordPort, overseaPerformancePort);
    }

    @Test
    @DisplayName("비수집 장르 GENRE 검색어는 DB에 활성으로 남아 있어도 응답에서 가린다")
    void load_masksNonCollectedGenreKeywords() {
        when(searchKeywordPort.findAllByDeletedFalse()).thenReturn(List.of(
                new SearchKeyword(KeywordType.GENRE, "CLASSICAL"),
                new SearchKeyword(KeywordType.GENRE, "PLAY"),
                new SearchKeyword(KeywordType.GENRE, "COMPLEX")));
        when(overseaPerformancePort.findTop3CountriesByCount()).thenReturn(List.of());

        Map<KeywordType, List<String>> result = searchKeywordCacheService.getAllKeywords();

        assertThat(result.get(KeywordType.GENRE)).containsExactly("PLAY");
    }

    @Test
    @DisplayName("GENRE/FREE는 DB 활성 검색어로, OVERSEA는 DB 값이 아니라 상위 3개국 이름 + etc로 채운다")
    void load_buildsFromDbAndComputedOversea() {
        when(searchKeywordPort.findAllByDeletedFalse()).thenReturn(List.of(
                new SearchKeyword(KeywordType.GENRE, "MUSICAL"),
                new SearchKeyword(KeywordType.GENRE, "PLAY"),
                new SearchKeyword(KeywordType.FREE, KeywordType.FREE_LABEL),
                new SearchKeyword(KeywordType.OVERSEA, "US")));
        when(overseaPerformancePort.findTop3CountriesByCount()).thenReturn(List.of(CountryCode.US, CountryCode.MX));

        Map<KeywordType, List<String>> result = searchKeywordCacheService.getAllKeywords();

        assertThat(result.get(KeywordType.GENRE)).containsExactly("MUSICAL", "PLAY");
        assertThat(result.get(KeywordType.FREE)).containsExactly(KeywordType.FREE_LABEL);
        assertThat(result.get(KeywordType.OVERSEA)).containsExactly(
                CountryCode.US.getCountryName(), CountryCode.MX.getCountryName(), CountryCode.ETC.getCountryName());
    }

    @Test
    @DisplayName("두 번째 조회부터는 DB를 다시 조회하지 않고 캐시 값을 돌려준다")
    void secondCall_hitsCache() {
        when(searchKeywordPort.findAllByDeletedFalse()).thenReturn(List.of());
        when(overseaPerformancePort.findTop3CountriesByCount()).thenReturn(List.of());

        searchKeywordCacheService.getAllKeywords();
        searchKeywordCacheService.getAllKeywords();

        verify(searchKeywordPort, times(1)).findAllByDeletedFalse();
    }

    @Test
    @DisplayName("검색어 변경 이벤트(커밋 후)를 받으면 캐시를 비워 다음 조회 때 DB를 다시 읽는다")
    void changedEvent_invalidatesCache() {
        when(searchKeywordPort.findAllByDeletedFalse()).thenReturn(List.of());
        when(overseaPerformancePort.findTop3CountriesByCount()).thenReturn(List.of());

        searchKeywordCacheService.getAllKeywords();
        searchKeywordCacheService.onSearchKeywordChanged(new SearchKeywordChangedEvent());
        searchKeywordCacheService.getAllKeywords();

        verify(searchKeywordPort, times(2)).findAllByDeletedFalse();
    }

    @Test
    @DisplayName("변경 이벤트 리스너는 AFTER_COMMIT 단계로 선언돼 있다")
    void listener_isAfterCommit() throws NoSuchMethodException {
        TransactionalEventListener listener = SearchKeywordCacheService.class
                .getMethod("onSearchKeywordChanged", SearchKeywordChangedEvent.class)
                .getAnnotation(TransactionalEventListener.class);

        assertThat(listener).isNotNull();
        assertThat(listener.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
    }
}
