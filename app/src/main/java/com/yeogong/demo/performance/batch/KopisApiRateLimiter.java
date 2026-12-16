package com.yeogong.demo.performance.batch;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * KOPIS Open API는 IP 기준 짧은 구간 내 버스트 요청을 차단한다 — curl로 외부에서 직접 재현해보니
 * 동시성 없이 순차 호출만 해도 10~20번째 근처에서 "400 Request Blocked"가 뜨고 몇 초 뒤 풀렸다.
 * fetch 스텝들(순차)과 detailManagerStep의 4개 파티션(병렬)이 전부 같은 키의 버킷 하나를 공유해,
 * 배치 전체를 통틀어 평균 초당 {@link #PERMITS_PER_SECOND}건으로 맞추되, capacity를 1로 둬서
 * 순간적으로 여러 건을 몰아 쓰는 버스트 자체를 없앴다(capacity=용량=10이면 첫 순간에 10연발이
 * 가능해 버스트 차단에 그대로 걸림). {@link com.yeogong.demo.config.RateLimitConfig}가 제공하는
 * Redisson 기반 {@link ProxyManager}를 그대로 재사용한다(새 Redis 커넥션 없음).
 *
 * <p>{@code RateLimitAop}(HTTP 요청용)는 토큰이 없으면 즉시 거부하지만, 이쪽은 배치라 지연은
 * 괜찮고 실패해서 재시도하는 비용이 더 크므로 {@link Bucket#asBlocking()}으로 토큰이 찰 때까지
 * 기다린다.</p>
 */
@Component
@RequiredArgsConstructor
public class KopisApiRateLimiter {

    private static final String BUCKET_KEY = "kopis:api-rate-limit";
    private static final int PERMITS_PER_SECOND = 1;
    private static final Duration REFILL_INTERVAL = Duration.ofSeconds(1).dividedBy(PERMITS_PER_SECOND);

    private final ProxyManager<String> bucket4jProxyManager;

    public void acquire() {
        Supplier<BucketConfiguration> configSupplier = () -> BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(1)
                        .refillIntervally(1, REFILL_INTERVAL)
                        .build())
                .build();

        Bucket bucket = bucket4jProxyManager.builder().build(BUCKET_KEY, configSupplier);
        try {
            bucket.asBlocking().consume(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("KOPIS API 호출 대기 중 인터럽트됨", e);
        }
    }
}
