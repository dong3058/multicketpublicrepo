package com.yeogong.demo.performance.festival.service;

import com.github.benmanes.caffeine.cache.Ticker;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.domain.FestivalGroupSnapshot;
import com.yeogong.demo.performance.festival.dto.FestivalCardResponse;
import com.yeogong.demo.performance.festival.port.FestivalGroupPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 연극제·축제 탭 목록 캐시 — 같은 날은 DB를 한 번만 읽고, 무효화·날짜 변경·만료 때만 다시 읽는다. */
@ExtendWith(MockitoExtension.class)
class FestivalCardCacheServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    @Mock private FestivalGroupPort festivalGroupPort;
    @Mock private OutboxEventPublisher outboxEventPublisher;

    private final MutableTicker ticker = new MutableTicker();
    private FestivalCardCacheService cacheService;

    @BeforeEach
    void setUp() {
        cacheService = new FestivalCardCacheService(festivalGroupPort, ticker);
    }

    @Test
    @DisplayName("같은 날 여러 번 조회해도 DB는 한 번만 읽는다")
    void sameDay_loadsOnce() {
        when(festivalGroupPort.findVisibleGroups(TODAY)).thenReturn(groups(3));

        cacheService.get(TODAY);
        cacheService.get(TODAY);
        cacheService.get(TODAY);

        verify(festivalGroupPort, times(1)).findVisibleGroups(TODAY);
    }

    @Test
    @DisplayName("날짜가 바뀌면 새 날짜 기준으로 다시 읽는다")
    void nextDay_reloads() {
        when(festivalGroupPort.findVisibleGroups(any())).thenReturn(groups(1));

        cacheService.get(TODAY);
        cacheService.get(TODAY.plusDays(1));

        verify(festivalGroupPort).findVisibleGroups(TODAY);
        verify(festivalGroupPort).findVisibleGroups(TODAY.plusDays(1));
    }

    @Test
    @DisplayName("무효화(재계산·숨기기·합치기 커밋 뒤)하면 다음 조회가 다시 읽는다")
    void invalidateAll_reloads() {
        when(festivalGroupPort.findVisibleGroups(TODAY)).thenReturn(groups(1));

        cacheService.get(TODAY);
        cacheService.invalidateAll();
        cacheService.get(TODAY);

        verify(festivalGroupPort, times(2)).findVisibleGroups(TODAY);
    }

    @Test
    @DisplayName("무효화가 닿지 않아도 10분이 지나면 다시 읽는다")
    void expiresAfterWrite() {
        when(festivalGroupPort.findVisibleGroups(TODAY)).thenReturn(groups(1));

        cacheService.get(TODAY);
        ticker.advance(FestivalCardCacheService.EXPIRE_AFTER_WRITE.plusSeconds(1));
        cacheService.get(TODAY);

        verify(festivalGroupPort, times(2)).findVisibleGroups(TODAY);
    }

    @Test
    @DisplayName("탭 목록은 캐시된 카드 전체를 한 번에 내려주고, 반복 조회해도 DB는 한 번만 읽는다")
    void getCards_returnsAllFromCache() {
        when(festivalGroupPort.findVisibleGroups(any())).thenReturn(groups(5));
        FestivalGroupService service = new FestivalGroupService(festivalGroupPort, cacheService, outboxEventPublisher);

        List<FestivalCardResponse> first = service.getCards();
        List<FestivalCardResponse> second = service.getCards();

        assertThat(first).extracting(FestivalCardResponse::groupId).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(second).isEqualTo(first);
        verify(festivalGroupPort, times(1)).findVisibleGroups(any());
    }

    private static List<FestivalGroup> groups(int count) {
        return LongStream.rangeClosed(1, count)
                .mapToObj(id -> {
                    FestivalGroup group = FestivalGroup.create("축제" + id + "_2026", 2026);
                    ReflectionTestUtils.setField(group, "id", id);
                    group.applySnapshot(new FestivalGroupSnapshot("축제" + id, null,
                            LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2026, 12, 31, 0, 0),
                            "poster", id, 2));
                    return group;
                })
                .toList();
    }

    private static final class MutableTicker implements Ticker {
        private final AtomicLong nanos = new AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }
}
