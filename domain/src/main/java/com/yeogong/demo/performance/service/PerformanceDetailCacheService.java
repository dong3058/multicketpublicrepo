package com.yeogong.demo.performance.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.service.TicketAccountService;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 공개 경로("GET /api/performances/{id}", {@link PerformanceService#getPerformanceDetail}) 전용
 * L1(인메모리, Caffeine) 캐시. 크리에이터/관리자용 공연 상세 조회({@code CreatorService},
 * {@code AdminService})는 이 캐시를 거치지 않고 항상 최신 데이터를 직접 조회한다.
 *
 * <p><b>refreshAfterWrite(2분)</b>: 마지막 write로부터 2분이 지난 뒤 접근이 들어오면, 그 접근은
 * 일단 캐시에 남아 있던(약간 stale할 수 있는) 값을 즉시 반환하고, 동시에 전용 스레드풀({@link
 * #refreshExecutor})로 DB 재조회를 백그라운드로 시작한다 — 호출 스레드는 절대 블로킹되지 않는다.
 * 이는 Caffeine의 {@code CacheLoader.reload()} 기본 구현이 {@link #refreshExecutor}(=Caffeine
 * builder의 executor) 위에서 비동기로 실행되기 때문에 별도 구현 없이 성립한다.
 *
 * <p><b>expireAfterWrite(10분)</b>: 마지막 write로부터 10분이 지나면 항목이 캐시에서 완전히
 * evict된다. 이후 최초 접근은 진짜 캐시 미스이므로 그 스레드가 동기적으로 DB를 조회해 채우며,
 * 이 write가 refreshAfterWrite/expireAfterWrite 두 타이머를 모두 새로 리셋한다.
 *
 * <p><b>maximumSize(1000)</b>: 항목 개수를 최대 1000개(=최근 조회된 공연 1000개)로 제한한다.
 * 항목별 정확한 메모리 크기를 추정하는 대신 개수로만 단순하게 제한한다 — 초과 시 Caffeine의
 * W-TinyLFU 정책이 최근성·빈도가 낮은(cold) 항목부터 evict한다.
 *
 * <p><b>이 캐시에는 공연 자체 정보와 할인(discount) 정보까지만 들어간다</b> — 회차별 잔여 좌석 수를
 * 담은 {@code ticketDates}와 {@code isFavorite}은 캐시에 절대 들어가지 않고, 매 요청마다 라이브로
 * 조회해 캐시된 값 위에 조립한다({@link PerformanceService#getPerformanceDetail}). 잔여 좌석은
 * 예매 가능 여부를 좌우하는 값이라 몇 분이라도 stale하면 매진된 회차를 예매 가능한 것처럼 보여주는
 * 문제가 생길 수 있어 캐시 대상에서 제외했다 — 반면 할인 정보는 표시용 성격이 강해 stale 허용
 * 범위 안에 남겨뒀다.
 *
 * <p><b>isFavorite은 캐시에 절대 들어가지 않는다</b> — {@link #load} 결과는 항상
 * {@code isFavorite=false}로 조립되고, 캐시된 값을 실제 응답으로 내려주는 시점({@link
 * PerformanceService#getPerformanceDetail})에 그 회원의 실제 즐겨찾기 여부를 매번 덮어씌운다.
 * 즉 즐겨찾기 최신화는 캐시 갱신(refresh/expire)이 아니라 "데이터를 응답으로 내려줄 때"마다
 * 일어난다 — 회원마다 다른 값을 id 하나짜리 캐시 엔트리에 넣을 방법이 없기도 하고, 즐겨찾기
 * 여부는 애초에 DB 부하가 큰 값이 아니라 캐싱할 필요가 없기 때문이다.
 *
 * <p><b>할인 정보가 최대 10분까지 stale할 수 있다는 트레이드오프를 감수한다</b> —
 * 공연 상세 조회는 트래픽이 몰리는 공개 경로라 DB 부하를 낮추는 이득이, 할인 표시가 몇 분
 * 지연될 수 있는 단점보다 크다고 판단했다(잔여 좌석·예매 가능 여부는 캐시를 거치지 않고 항상
 * 라이브로 조회하므로 이 캐시의 staleness가 초과 판매나 매진 오표시로 이어지지 않는다).
 */
@Service
public class PerformanceDetailCacheService {

    /** 2분 지나면 백그라운드 비동기 갱신을 트리거한다(호출 스레드는 stale 값을 즉시 받는다). */
    private static final Duration REFRESH_AFTER_WRITE = Duration.ofMinutes(2);
    /** 10분 지나면 항목이 완전히 evict된다(다음 접근은 동기 재조회 + 타이머 리셋). */
    private static final Duration EXPIRE_AFTER_WRITE = Duration.ofMinutes(10);
    /** 캐시에 동시에 담아 둘 수 있는 공연 상세 항목 수 상한 — 너무 커지지 않도록 거는 한도. */
    private static final long DEFAULT_MAX_CACHE_SIZE = 1000;

    // 테스트(같은 패키지)가 대기 중인 백그라운드 갱신/eviction 정리를 관찰·강제할 수 있도록 default 접근.
    final LoadingCache<Long, PerformanceDetail> cache;
    final ExecutorService refreshExecutor;

    // 클래스에 생성자가 2개(운영용/테스트용) 있어 Spring의 "생성자 1개면 자동 @Autowired" 규칙이
    // 적용되지 않으므로, 어느 생성자를 쓸지 명시적으로 지정한다 — 없으면 기본 생성자를 찾다가
    // BeanCreationException이 난다.
    @Autowired
    public PerformanceDetailCacheService(PerformancePort performancePort,
                                          TicketAccountService ticketAccountService) {
        this(performancePort, ticketAccountService, Ticker.systemTicker(), DEFAULT_MAX_CACHE_SIZE);
    }

    /** 테스트가 시간 흐름(Ticker)과 최대 항목 수를 직접 제어할 수 있도록 열어둔 패키지 전용 생성자. */
    PerformanceDetailCacheService(PerformancePort performancePort,
                                   TicketAccountService ticketAccountService,
                                   Ticker ticker,
                                   long maxSize) {
        AtomicInteger threadCount = new AtomicInteger();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "perf-detail-cache-refresh-" + threadCount.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        // 공유 ForkJoinPool.commonPool()을 DB 조회(블로킹 JDBC) 갱신 작업이 점유하지 않도록 전용 풀을 둔다.
        this.refreshExecutor = Executors.newFixedThreadPool(2, threadFactory);
        this.cache = Caffeine.newBuilder()
                .ticker(ticker)
                .executor(refreshExecutor)
                .refreshAfterWrite(REFRESH_AFTER_WRITE)
                .expireAfterWrite(EXPIRE_AFTER_WRITE)
                .maximumSize(maxSize)
                .build(id -> load(id, performancePort, ticketAccountService));
    }

    /**
     * 공연 상세(공연 정보 + 할인)를 L1 캐시에서 조회한다. 캐시 미스면 이 호출 스레드가 직접 DB를
     * 조회해 채우며, 동시에 같은 id로 들어온 다른 스레드들은 이 조회가 끝날 때까지 대기했다가 같은
     * 결과를 받는다(Caffeine {@code LoadingCache}의 per-key 단일 로딩 보장).
     *
     * <p>반환값의 {@code ticketDates}는 항상 빈 리스트, {@code isFavorite}은 항상 false로 캐시되어
     * 있다 — 둘 다 캐시에 넣을 수 없거나(회원마다 다름) 캐시하면 안 되는(예매 가능 여부에 직결)
     * 값이므로, 호출부({@link PerformanceService#getPerformanceDetail})가 매 요청마다 라이브로
     * 조회해 덮어써야 한다.
     */
    public PerformanceDetail get(Long performanceId) {
        return cache.get(performanceId);
    }

    /** 공연 정보가 갱신되는 관리/크리에이터 경로에서 캐시를 즉시 무효화하고 싶을 때 사용한다. */
    public void invalidate(Long performanceId) {
        cache.invalidate(performanceId);
    }

    /** 여러 공연을 한 번에 무효화한다(회원 탈퇴 후처리용). */
    public void invalidateAll(Collection<Long> performanceIds) {
        cache.invalidateAll(performanceIds);
    }

    @PreDestroy
    void shutdown() {
        refreshExecutor.shutdown();
    }

    // ticketDates는 예매 가능 여부에 직결돼 stale하면 안 되므로 캐시에 넣지 않고 항상 빈 리스트로
    // 조립한다 — 호출부(PerformanceService#getPerformanceDetail)가 매 요청마다 라이브로 채운다.
    // isFavorite도 회원마다 달라 캐시에 넣을 수 없으므로 항상 false로 조립한다.
    private static PerformanceDetail load(Long id, PerformancePort performancePort,
                                           TicketAccountService ticketAccountService) {
        Performance performance = performancePort.findPerformanceById(id);
        List<DiscountDto> discounts = ticketAccountService.getActiveDiscountsByPerformanceId(id);
        return PerformanceDetail.from(performance, List.of(), discounts, false).toBuilder()
                .cachedSeasons(ticketAccountService.findSeasons(id))
                .cachedSeasonMinPrices(ticketAccountService.getMinPricesBySeason(id))
                .build();
    }
}
