package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.github.benmanes.caffeine.cache.Ticker;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.ticket.service.TicketAccountService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * PerformanceDetailCacheService(공개 경로 전용 L1 캐시)의 캐시 동작 자체를 검증한다.
 * 실제 시간을 기다리지 않도록 {@link MutableTicker}로 Caffeine의 시간 흐름을 직접 제어한다.
 */
@ExtendWith(MockitoExtension.class)
class PerformanceDetailCacheServiceTest {

    @Mock private PerformancePort performancePort;
    @Mock private TicketAccountService ticketAccountService;

    private MutableTicker ticker;
    private PerformanceDetailCacheService cacheService;

    @AfterEach
    void tearDown() {
        if (cacheService != null) {
            cacheService.shutdown();
        }
    }

    private void newCacheService(long maxSize) {
        ticker = new MutableTicker();
        cacheService = new PerformanceDetailCacheService(
                performancePort, ticketAccountService, ticker, maxSize);
    }

    private Performance buildPerformance(Long id, String title) {
        Performance perf = Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(1))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        ReflectionTestUtils.setField(perf, "id", id);
        return perf;
    }

    /** 타임아웃까지 50ms 간격으로 assertion을 재시도한다(백그라운드 갱신 완료를 기다릴 때 사용). */
    private void awaitUntil(Duration timeout, Runnable assertion) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        AssertionError lastFailure;
        do {
            try {
                assertion.run();
                return;
            } catch (AssertionError e) {
                lastFailure = e;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("대기 중 인터럽트", ie);
                }
            }
        } while (System.currentTimeMillis() < deadline);
        throw lastFailure;
    }

    // ─────────────────────────────────────────────────────────────
    // 캐시 미스 + 동시 요청 — 단 한 스레드만 DB를 조회하고 나머지는 그 결과를 공유해서 받는다
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("캐시가 없는 상태에서 동시 요청이 들어오면")
    class ConcurrentMissRequests {

        @Test
        @DisplayName("동시에 20개 요청이 들어와도 DB 조회는 정확히 1회만 발생하고 모두 같은 결과를 받는다")
        void onlyOneThreadLoadsFromDb() throws InterruptedException {
            newCacheService(1000); // 운영 기본값(maximumSize)과 동일 — 이 테스트들은 eviction과 무관
            Long id = 1L;
            Performance performance = buildPerformance(id, "동시성 테스트 공연");
            AtomicInteger loadCount = new AtomicInteger();
            when(performancePort.findPerformanceById(id)).thenAnswer(invocation -> {
                loadCount.incrementAndGet();
                Thread.sleep(200); // 여러 스레드가 동시에 몰릴 시간을 벌어준다
                return performance;
            });
            when(ticketAccountService.getActiveDiscountsByPerformanceId(id)).thenReturn(List.of());

            int threadCount = 20;
            ExecutorService pool = Executors.newFixedThreadPool(threadCount);
            CountDownLatch startSignal = new CountDownLatch(1);
            CountDownLatch doneSignal = new CountDownLatch(threadCount);
            List<PerformanceDetail> results = new CopyOnWriteArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                pool.submit(() -> {
                    try {
                        startSignal.await();
                        results.add(cacheService.get(id));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneSignal.countDown();
                    }
                });
            }
            startSignal.countDown();
            boolean finished = doneSignal.await(5, TimeUnit.SECONDS);
            pool.shutdown();

            assertThat(finished).isTrue();
            assertThat(loadCount.get()).isEqualTo(1);
            assertThat(results).hasSize(threadCount);
            assertThat(results).allSatisfy(r -> assertThat(r.getTitle()).isEqualTo("동시성 테스트 공연"));
        }
    }

    // ─────────────────────────────────────────────────────────────
    // refreshAfterWrite(2분) — 비동기 백그라운드 갱신
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("refreshAfterWrite(2분)가 지난 뒤 접근하면")
    class RefreshAfterWriteBehavior {

        @Test
        @DisplayName("호출 스레드는 블로킹 없이 stale 값을 즉시 받고, 갱신은 백그라운드에서 비동기로 일어난다")
        void staleValueReturnedImmediately_thenUpdatedInBackground() throws InterruptedException {
            newCacheService(1000); // 운영 기본값(maximumSize)과 동일 — 이 테스트들은 eviction과 무관
            Long id = 1L;
            Performance oldPerformance = buildPerformance(id, "이전 제목");
            Performance newPerformance = buildPerformance(id, "갱신된 제목");
            AtomicInteger loadCount = new AtomicInteger();
            CountDownLatch reloadStarted = new CountDownLatch(1);
            CountDownLatch releaseReload = new CountDownLatch(1);

            when(performancePort.findPerformanceById(id)).thenAnswer(invocation -> {
                int call = loadCount.incrementAndGet();
                if (call == 1) {
                    return oldPerformance;
                }
                reloadStarted.countDown();
                releaseReload.await(2, TimeUnit.SECONDS);
                return newPerformance;
            });
            when(ticketAccountService.getActiveDiscountsByPerformanceId(id)).thenReturn(List.of());

            PerformanceDetail first = cacheService.get(id);
            assertThat(first.getTitle()).isEqualTo("이전 제목");

            ticker.advance(Duration.ofMinutes(2).plusSeconds(1));

            long start = System.nanoTime();
            PerformanceDetail duringRefresh = cacheService.get(id);
            long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

            // 백그라운드 재조회가 releaseReload를 기다리는 동안에도 호출 스레드는 즉시 리턴받는다(블로킹 없음).
            assertThat(elapsedMs).isLessThan(500);
            assertThat(duringRefresh.getTitle()).isEqualTo("이전 제목");
            assertThat(reloadStarted.await(2, TimeUnit.SECONDS)).isTrue();

            releaseReload.countDown();

            awaitUntil(Duration.ofSeconds(2), () ->
                    assertThat(cacheService.get(id).getTitle()).isEqualTo("갱신된 제목"));
            assertThat(loadCount.get()).isEqualTo(2);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // expireAfterWrite(10분) — 완전 evict 및 타이머 리셋
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("expireAfterWrite(10분)가 지나면")
    class ExpireAfterWriteBehavior {

        @Test
        @DisplayName("항목이 완전히 evict되어 동기적으로 재조회되고, 그 시점부터 두 타이머가 새로 시작된다")
        void expiredEntry_reloadsSynchronously_andResetsTimers() {
            newCacheService(1000); // 운영 기본값(maximumSize)과 동일 — 이 테스트들은 eviction과 무관
            Long id = 1L;
            List<Performance> versions = List.of(
                    buildPerformance(id, "1차 제목"),
                    buildPerformance(id, "2차 제목"),
                    buildPerformance(id, "3차 제목"));
            AtomicInteger loadCount = new AtomicInteger();
            when(performancePort.findPerformanceById(id)).thenAnswer(invocation -> {
                int call = loadCount.getAndIncrement();
                return versions.get(Math.min(call, versions.size() - 1));
            });
            when(ticketAccountService.getActiveDiscountsByPerformanceId(id)).thenReturn(List.of());

            PerformanceDetail first = cacheService.get(id);
            assertThat(first.getTitle()).isEqualTo("1차 제목");
            assertThat(loadCount.get()).isEqualTo(1);

            // expireAfterWrite(10분) 경과 → 완전 evict. 이 스레드가 직접 동기적으로 재조회하며 최신값을 즉시 받는다(stale 아님).
            ticker.advance(Duration.ofMinutes(10).plusSeconds(1));
            PerformanceDetail second = cacheService.get(id);
            assertThat(second.getTitle()).isEqualTo("2차 제목");
            assertThat(loadCount.get()).isEqualTo(2);

            // 타이머가 리셋됐는지 확인: 두 번째 write 시점 기준 2분 미만이면 아직 refresh가 트리거되지 않는다.
            ticker.advance(Duration.ofMinutes(1).plusSeconds(59));
            PerformanceDetail stillFresh = cacheService.get(id);
            assertThat(stillFresh.getTitle()).isEqualTo("2차 제목");
            assertThat(loadCount.get()).isEqualTo(2);

            // 두 번째 write 시점 기준 2분을 넘기면 그제서야 refresh가 트리거된다
            // (타이머가 최초 write가 아니라 리셋된 시점부터 다시 계산됐다는 증거).
            // 이 mock 로더는 지연이 없어 백그라운드 reload가 사실상 즉시 끝날 수 있다 — Caffeine의
            // refreshIfNeeded()는 트리거한 그 호출 자체도 reload가 그새 끝났으면 새 값을 바로
            // 반환할 수 있다(Async.getIfReady로 완료 여부를 그 자리에서 확인하는 구현이라 "항상
            // stale 값만 반환"을 보장하지 않는다 — 그 보장은 RefreshAfterWriteBehavior 테스트처럼
            // reload가 느릴 때만 유효하다). 그래서 여기서는 반환값의 신구 여부를 단정하지 않고,
            // 결과적으로 reload가 실제로 일어났는지(loadCount==3, 최종값="3차 제목")만 확인한다.
            ticker.advance(Duration.ofSeconds(2));
            cacheService.get(id);

            awaitUntil(Duration.ofSeconds(2), () -> {
                assertThat(cacheService.get(id).getTitle()).isEqualTo("3차 제목");
                assertThat(loadCount.get()).isEqualTo(3);
            });
        }
    }

    // ─────────────────────────────────────────────────────────────
    // maximumSize — 캐시가 꽉 차면(항목 개수 기준) 우선순위 낮은(cold) 항목이 evict된다
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("항목 수가 maximumSize를 넘으면")
    class MaximumSizeEviction {

        @Test
        @DisplayName("자주 조회되는 항목은 남고, 한 번만 조회되고 잊혀진 항목은 evict된다")
        void coldEntriesEvicted_hotEntrySurvives() {
            // W-TinyLFU는 "예전에 한 번 몰아서 많이 조회됐던" 항목이 아니라 "지금도 계속 재조회되는"
            // 항목을 보호한다 — 빈도 사케치에 기록된 카운트만으로 window 밖(probation)에서 살아남는
            // 게 아니라, probation에 있는 동안 실제로 다시 히트해야 protected로 승격되어 안전해진다.
            // 그래서 hotKey를 맨 처음에 몰아서 200번 조회하고 이후로는 손대지 않는 방식으로는(실측
            // 결과 매번 evict됨) 신뢰성 있게 재현되지 않는다 — 콜드 키들을 채워 넣는 동안에도
            // hotKey를 주기적으로 계속 재조회해 "지금도 인기 있는 공연"을 흉내내야 한다.
            long tinyMaxSize = 100;
            newCacheService(tinyMaxSize);

            int coldKeyCount = 500;
            when(ticketAccountService.getActiveDiscountsByPerformanceId(anyLong())).thenReturn(List.of());
            for (long id = 1; id <= coldKeyCount; id++) {
                when(performancePort.findPerformanceById(id)).thenReturn(buildPerformance(id, "공연" + id));
            }

            Long coldKey = 1L;
            Long hotKey = 2L;

            cacheService.get(coldKey); // 콜드 키 — 이후 다시 접근하지 않는다
            cacheService.get(hotKey);

            // maximumSize(100)를 훌쩍 넘길 만큼(총 500개) 새 항목을 채워 넣어 eviction을 강제하되,
            // hotKey는 그 사이사이 계속 재조회해 "지속적으로 인기 있는 공연"을 흉내낸다.
            for (long id = 3; id <= coldKeyCount; id++) {
                cacheService.get(id);
                if (id % 3 == 0) {
                    cacheService.get(hotKey);
                }
            }
            cacheService.cache.cleanUp();

            assertThat(cacheService.cache.getIfPresent(hotKey)).isNotNull();
            assertThat(cacheService.cache.getIfPresent(coldKey)).isNull();
            assertThat(cacheService.cache.estimatedSize()).isLessThanOrEqualTo(tinyMaxSize);
        }
    }

    /** Caffeine의 시간 흐름을 테스트가 직접 제어하기 위한 가짜 Ticker — 실제로 몇 분씩 기다리지 않아도 된다. */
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
