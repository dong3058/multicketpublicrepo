package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performance.dto.reponse.MainBannerPerformanceDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MainBannerCacheService} — 창작자 등록 공연을 먼저 채우고 부족한 자리만 KOPIS 공연으로
 * 채우는 선정 로직과, Caffeine L1 캐시가 재조회 없이 재사용되는지를 검증한다.
 * Redis/Postgres 등 외부 인프라와 무관한 순수 인메모리 캐시라 리포지토리는 Mockito로 대체한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("MainBannerCacheService")
class MainBannerCacheServiceTest {

    @Mock
    private PerformancePort performancePort;

    private MainBannerCacheService cacheService;

    @BeforeEach
    void setUp() {
        cacheService = new MainBannerCacheService(performancePort);
    }

    @Test
    @DisplayName("창작자 등록 공연이 BANNER_SIZE(5)만큼 차면 KOPIS 공연은 조회하지 않는다")
    void creatorPerformancesFillBannerSize_kopisNotQueried() {
        List<MainBannerPerformanceDto> fiveCreatorPerformances = dtos(5);
        when(performancePort.findMainBannerCandidates(eq(true), any(), anyInt()))
                .thenReturn(fiveCreatorPerformances);

        List<MainBannerPerformanceDto> result = cacheService.getMainBannerPerformances();

        assertThat(result).hasSize(5);
        verify(performancePort, never())
                .findMainBannerCandidates(eq(false), any(), anyInt());
    }

    @Test
    @DisplayName("창작자 등록 공연이 모자라면 남은 자리만큼 KOPIS 공연으로 채운다")
    void creatorPerformancesShort_fillsRemainderWithKopis() {
        when(performancePort.findMainBannerCandidates(eq(true), any(), eq(5)))
                .thenReturn(dtos(3));
        when(performancePort.findMainBannerCandidates(eq(false), any(), eq(2)))
                .thenReturn(dtos(2));

        List<MainBannerPerformanceDto> result = cacheService.getMainBannerPerformances();

        assertThat(result).hasSize(5);
        verify(performancePort).findMainBannerCandidates(eq(false), any(), eq(2));
    }

    @Test
    @DisplayName("같은 캐시 기간 안에 여러 번 호출해도 리포지토리는 한 번만 조회된다")
    void repeatedCalls_withinCachePeriod_hitRepositoryOnce() {
        when(performancePort.findMainBannerCandidates(eq(true), any(), anyInt()))
                .thenReturn(dtos(5));

        cacheService.getMainBannerPerformances();
        cacheService.getMainBannerPerformances();
        cacheService.getMainBannerPerformances();

        verify(performancePort, times(1))
                .findMainBannerCandidates(eq(true), ArgumentMatchers.any(LocalDateTime.class), anyInt());
    }

    @Test
    @DisplayName("invalidate() 호출 이후에는 다음 조회가 리포지토리를 다시 탄다")
    void invalidate_forcesNextCallToReload() {
        when(performancePort.findMainBannerCandidates(eq(true), any(), anyInt()))
                .thenReturn(dtos(5));

        cacheService.getMainBannerPerformances();
        cacheService.invalidate();
        cacheService.getMainBannerPerformances();

        verify(performancePort, times(2))
                .findMainBannerCandidates(eq(true), any(), anyInt());
    }

    private List<MainBannerPerformanceDto> dtos(int count) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> new MainBannerPerformanceDto(
                        (long) i, "poster-" + i, "공연" + i,
                        LocalDateTime.now().plusDays(i + 1), LocalDateTime.now().plusDays(i + 30), "극장" + i))
                .toList();
    }
}
