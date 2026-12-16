package com.yeogong.demo.redis;

import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.consent.ConsentCacheGenerationRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.jwt.JwtUtility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.connection.StringRedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(localhost:6379) 연결 기반 통합 테스트 — {@link RedisUserInfoService#evictKeysByPattern}이
 * (task.md 6번 지시사항이 알아두라고 한) 더 이상 원자적이지 않다는 트레이드오프를 실제로 검증한다:
 * SCAN 커서 왕복 + {@link RedisUserInfoService#flushUnlink} batch UNLINK가 여러 번에 걸쳐 진행되는
 * 동안, 그 패턴과 무관한 별개의 Redis 명령(다른 커넥션)이 막히지 않고 그 사이에 끼어들어(interleave)
 * 실행될 수 있는지 확인한다.
 * 예전 Lua 스크립트 방식이었다면 Redis가 그 스크립트 전체를 하나의 명령으로 실행하는 동안 다른 명령이
 * 끼어들 수 없었을 것이므로, 이 테스트가 통과한다는 것 자체가 원자성이 사라졌다는 증거다.
 */
@SpringBootTest(classes = {
        JacksonAutoConfiguration.class, RedisConfig.class, RedisUserInfoService.class, JwtUtility.class})
@ActiveProfiles("test")
class RedisUserInfoServiceEvictKeysByPatternInterleavingTest {

    // SCAN_BATCH_SIZE(500)의 여러 배로 잡아 SCAN+flushUnlink 왕복이 다회 발생하도록 강제한다 —
    // 왕복이 한 번뿐이면 다른 스레드가 끼어들 실행 구간 자체가 너무 짧아진다.
    private static final int SEED_COUNT = 20_000;
    private static final String PATTERN_PREFIX = "member-info-key-interleave-test-";
    private static final String UNRELATED_PROBE_KEY = "interleave-test-unrelated-probe-key";

    @Autowired private RedisUserInfoService redisUserInfoService;
    @Autowired private StringRedisTemplate stringRedisTemplate;
    // RedisUserInfoService가 생성자 의존성으로 요구하지만, 이 테스트는 evictKeysByPattern을 직접
    // 호출해 currentGeneration()의 DB 폴백 경로를 타지 않는다 — 컨텍스트 기동용으로만 목을 둔다.
    @MockBean private ConsentCacheGenerationRepository consentCacheGenerationRepository;

    @AfterEach
    void cleanup() {
        Set<String> leftover = stringRedisTemplate.keys(PATTERN_PREFIX + "*");
        if (leftover != null && !leftover.isEmpty()) {
            stringRedisTemplate.delete(leftover);
        }
        stringRedisTemplate.delete(UNRELATED_PROBE_KEY);
    }

    @Test
    @DisplayName("evictKeysByPattern이 SCAN+pipeline flush를 여러 번 왕복하는 동안, 패턴과 무관한 별개 Redis 명령이 막히지 않고 그 사이에 끼어들 수 있다")
    void evictKeysByPattern_unrelatedRedisCommandsCanInterleave_whileFlushingInProgress() throws InterruptedException {
        // 패턴에 매칭되는 키를 대량으로 시드한다 — 개별 SET 대신 pipeline으로 한 번에 적재해 준비 시간을 줄인다.
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection stringConnection = (StringRedisConnection) connection;
            IntStream.range(0, SEED_COUNT)
                    .forEach(i -> stringConnection.set(PATTERN_PREFIX + i, "v"));
            return null;
        });

        long start = System.nanoTime();
        AtomicLong evictionEndNanos = new AtomicLong(-1);
        List<Long> unrelatedOpTimestamps = Collections.synchronizedList(new ArrayList<>());

        Thread evictionThread = new Thread(() -> {
            redisUserInfoService.evictKeysByPattern(PATTERN_PREFIX + "*");
            evictionEndNanos.set(System.nanoTime());
        }, "eviction-thread");

        // eviction과 무관한, 별개 목적의 Redis 사용 로직을 흉내낸다(다른 키, 다른 커넥션) — 이게
        // eviction 실행 구간 도중에도 완료될 수 있는지가 이 테스트의 핵심 관심사다.
        Thread unrelatedThread = new Thread(() -> {
            while (evictionEndNanos.get() == -1) {
                stringRedisTemplate.opsForValue().set(UNRELATED_PROBE_KEY, "x");
                unrelatedOpTimestamps.add(System.nanoTime());
            }
        }, "unrelated-redis-user-thread");

        evictionThread.start();
        unrelatedThread.start();
        evictionThread.join(30_000);
        unrelatedThread.join(30_000);

        long end = evictionEndNanos.get();
        assertThat(end).as("evictKeysByPattern이 시간 내에 끝났어야 한다").isNotEqualTo(-1L);

        long interleavedCount = unrelatedOpTimestamps.stream()
                .filter(ts -> ts > start && ts < end)
                .count();

        assertThat(interleavedCount)
                .as("evictKeysByPattern 실행 도중(=SCAN/pipeline 왕복 사이) 완료된 별개 Redis 명령 수 — "
                        + "0이면 eviction이 통째로 다른 Redis 사용을 블로킹했다는 뜻")
                .isGreaterThan(0);

        // eviction이 패턴 전체를 실제로 지웠는지도 함께 확인 — interleaving 검증과 별개로 기능 자체가
        // 깨지지 않았음을 보장한다.
        assertThat(stringRedisTemplate.keys(PATTERN_PREFIX + "*")).isEmpty();
    }
}
