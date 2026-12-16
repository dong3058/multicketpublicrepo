package com.yeogong.demo.config.web;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.redisson.Bucket4jRedisson;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.command.CommandAsyncExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Bucket4j가 유저별(또는 임의 키별) 버킷 상태를 저장·조회하는 데 쓰는 Redisson 기반 {@link ProxyManager}.
 *
 * <p>이미 등록된 {@link RedissonClient} 빈의 커넥션을 그대로 재사용한다 — Jedis/Lettuce 같은
 * 별도 Redis 클라이언트나 커넥션 풀을 새로 만들지 않는다. 분산락({@code DistributedLockAop})이 쓰는
 * 것과 동일한 Redis 인스턴스에 버킷 상태가 저장된다(키 프리픽스로만 네임스페이스 구분).</p>
 *
 * <p>버킷은 마지막 갱신 후 일정 시간 접근이 없으면 Redis에서 자동 만료되도록
 * {@code ExpirationAfterWriteStrategy}를 건다 — 그렇지 않으면 한 번 생성된 유저별 버킷 키가
 * Redis에 영구히 남아 메모리를 계속 잡아먹는다.</p>
 */
@Configuration
public class RateLimitConfig {

    /** 마지막 접근 후 이 시간 동안 미사용이면 Redis에서 버킷 키가 자동 삭제된다.
     *
     * 정확히는 BUCKET이 꽉차고나서 몇분동안 살릴지를 의미한다.
     * 만약 BUCKET이 빌경우 다시 꽉차는 시간+BUCKET_IDLE_TTL 타임으로 다시 재계산된다.
     * 즉 매번 사용할때마다 TTL이 재설정되고 꽉차고나서 TTL시간동안 접근이 없으면 자동으로 사라진다는말.
     * 누군가가 연속으로 5번쓸경우  이 5번을 마져 채우는시간+TTL로 다시 설정된다이말.
     * */
    private static final Duration BUCKET_IDLE_TTL = Duration.ofMinutes(10);
    @Bean
    public ProxyManager<String> bucket4jProxyManager(RedissonClient redissonClient) {
        CommandAsyncExecutor commandExecutor = ((Redisson) redissonClient).getCommandExecutor();

        return Bucket4jRedisson.casBasedBuilder(commandExecutor)
                .expirationAfterWrite(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(BUCKET_IDLE_TTL))
                .build();
    }
}
