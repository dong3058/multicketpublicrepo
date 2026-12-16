package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.redis.service.RedisUserLogBuffer;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(localhost:6379) 기반 — {@link RedisUserLogBuffer}가 로그를 JSON으로 왕복하고, 비우기(MULTI/EXEC)가
 * 원자적이라 비우는 도중 들어온 로그를 잃지 않는지 검증한다.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
@DisplayName("RedisUserLogBuffer — 실제 Redis")
class RedisUserLogBufferTest {

    private static final String KEY = "userlog:buffer";

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private RedisUserLogBuffer buffer;
    @Autowired private StringRedisTemplate redisTemplate;

    @BeforeEach
    @AfterEach
    void clear() {
        redisTemplate.delete(KEY);
    }

    @Test
    @DisplayName("넣은 순서대로 꺼내고, 꺼낸 뒤 버퍼는 비어 있다")
    void appendThenDrain_roundTripsAndEmpties() {
        buffer.append(log(1L));
        buffer.append(log(2L));

        List<UserLog> drained = buffer.drainAll();

        assertThat(drained).extracting(UserLog::getRefId).containsExactly(1L, 2L);
        assertThat(drained.get(0).getActionType()).isEqualTo(ActionType.PERFORMANCE_VIEW);
        assertThat(redisTemplate.hasKey(KEY)).isFalse();
        assertThat(buffer.drainAll()).isEmpty();
    }

    @Test
    @DisplayName("restore로 되돌린 로그는 다음 drainAll에서 다시 꺼내진다")
    void restore_putsLogsBack() {
        buffer.restore(List.of(log(7L), log(8L)));

        assertThat(buffer.drainAll()).extracting(UserLog::getRefId).containsExactlyInAnyOrder(7L, 8L);
    }

    @Test
    @DisplayName("넣기와 비우기가 동시에 일어나도 로그를 잃거나 중복으로 꺼내지 않는다")
    void concurrentAppendAndDrain_losesNothing() throws Exception {
        int total = 2000;
        AtomicInteger drainedCount = new AtomicInteger();
        CountDownLatch appendsDone = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(5);

        for (int t = 0; t < 4; t++) {
            int offset = t * (total / 4);
            pool.submit(() -> {
                for (int i = 0; i < total / 4; i++) buffer.append(log((long) (offset + i)));
            });
        }
        pool.submit(() -> {
            while (appendsDone.getCount() > 0) drainedCount.addAndGet(buffer.drainAll().size());
        });
        pool.shutdown();
        // 넣는 스레드 4개가 끝날 때까지 기다린 뒤 비우기 스레드를 멈추고, 남은 것을 마저 꺼낸다.
        while (!pool.awaitTermination(50, TimeUnit.MILLISECONDS)) {
            if (redisTemplate.opsForList().size(KEY) != null && pool.isShutdown() && appendsDoneIfAllAppended(drainedCount, total)) {
                appendsDone.countDown();
            }
        }
        drainedCount.addAndGet(buffer.drainAll().size());

        assertThat(drainedCount.get()).isEqualTo(total);
    }

    // 꺼낸 수 + 아직 남은 수가 total이면 넣기가 모두 끝난 것이다.
    private boolean appendsDoneIfAllAppended(AtomicInteger drained, int total) {
        Long remaining = redisTemplate.opsForList().size(KEY);
        return drained.get() + (remaining == null ? 0 : remaining) >= total;
    }

    private UserLog log(Long refId) {
        return UserLog.builder()
                .refType(RefType.PERFORMANCE)
                .refId(refId)
                .actionType(ActionType.PERFORMANCE_VIEW)
                .actAt(LocalDateTime.now())
                .build();
    }
}
