package com.yeogong.demo.performance.overseas.batch;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Ticketmaster Discovery API 호출 속도 제한. 목록 수집·상세 단계(파티션 4개, 병렬)·묶음 백필이 전부 이 버킷 하나를
 * 공유한다. KOPIS와 같은 방식({@code KopisApiRateLimiter})으로 Redisson 기반 {@link ProxyManager}를 재사용하고,
 * 배치라 토큰이 찰 때까지 기다린다.
 *
 * <p>Discovery API 한도는 키당 초당 5회·하루 5,000회인데 dev·prod 서버가 같은 키를 쓴다. 버킷은 서버마다 따로인 Redis에
 * 있어 서버끼리는 나누지 못하므로, 서버당 초당 {@link #PERMITS_PER_SECOND}회로 잡아 두 서버가 동시에 돌아도 합이 5회를
 * 넘지 않게 한다. 하루 호출 수는 각 단계의 실행당 상한으로 맞춘다(TicketmasterBatchConfig, OverseaGroupBackfillBatchConfig).</p>
 */
@Component
@RequiredArgsConstructor
public class TicketmasterApiRateLimiter {

    private static final String BUCKET_KEY = "ticketmaster:api-rate-limit";
    private static final int PERMITS_PER_SECOND = 2;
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
            throw new IllegalStateException("Ticketmaster API 호출 대기 중 인터럽트됨", e);
        }
    }
}
