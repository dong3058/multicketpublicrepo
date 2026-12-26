package com.yeogong.demo.payment.pending;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;
import org.redisson.Redisson;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 실제 Redis(localhost:6379) 연결 기반 통합 테스트.
 * application-test.yaml 의 Redis 설정에 해당하는 Redis Stack 서버가 로컬에서 실행 중이어야
 * 합니다(docker-compose.yml의 redis 서비스).
 *
 * <p>{@link PendingOrderQueueConsumer}는 {@link org.springframework.context.SmartLifecycle}이라
 * 이 테스트의 Spring 컨텍스트가 뜨는 순간 이미 실제로 동작 중이다 — 대부분의 케이스는 그 살아있는
 * 컨슈머가 {@link PendingOrderCancellationService}(mock)를 실제로 호출하는지를 통해 "적재 → 지연
 * 만료 → 소비"라는 파이프라인 전체를 블랙박스로 검증한다. 재시작 시나리오(§4)만은 Spring이 관리하는
 * 컨슈머와 경합하지 않도록 별도 큐 이름으로 Redisson 메커니즘 자체를 직접 검증한다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
// 이 컨텍스트의 큐 컨슈머가 캐시된 채 살아 있으면 다른 큐 통합 테스트의 항목을 가로채므로 클래스가 끝나면 닫는다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PendingOrderQueueIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    @MockBean private PendingOrderCancellationService pendingOrderCancellationService;

    @Autowired private PendingOrderQueueProducer pendingOrderQueueProducer;
    @Autowired private CircuitBreakerRegistry circuitBreakerRegistry;

    @Value("${spring.data.redis.host}") private String redisHost;
    @Value("${spring.data.redis.port}") private int redisPort;
    @Value("${spring.data.redis.password}") private String redisPassword;

    @Autowired private RedissonClient redissonClient;

    // 서킷브레이커 OPEN 케이스는 처리하지 못한 아이템을 RETRY_DELAY_MINUTES(분 단위) 뒤로 재적재한다 — 실제 로컬
    // Redis에 남은 그 아이템이 다음 실행(또는 같은 실행의 다른 케이스)에서 뒤늦게 만료돼 mock 호출 검증을 오염시킨다.
    // 그래서 케이스마다 실제 지연 큐(Redisson이 쓰는 내부 키 포함)를 비워 서로 영향이 없게 한다.
    private static final String QUEUE_KEY_PATTERN = "*pending-order:delay-queue*";

    // 로컬 Redis와 다른 Spring 컨텍스트의 컨슈머가 같은 큐를 공유하므로, 이전 실행에서 남은 아이템과 id가 겹치지 않게
    // 케이스마다 새 주문 id를 만든다.
    private static long uniqueOrderId() {
        return 9_000_000_000L + (System.nanoTime() % 1_000_000_000L);
    }

    @BeforeEach
    void setUp() {
        redissonClient.getKeys().deleteByPattern(QUEUE_KEY_PATTERN);
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER).reset();
    }

    @AfterEach
    void tearDown() {
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER).reset();
        redissonClient.getKeys().deleteByPattern(QUEUE_KEY_PATTERN);
    }

    // ═══════════════════════════════════════════════════════════════
    // 1. 지연 준수 — 지연 전엔 처리되지 않고, 지연 후 실제로 컨슈머가 처리한다
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("offer() 후 지연이 지나기 전엔 처리되지 않고, 지연 후 컨슈머가 실제로 꺼내 처리한다")
    void offer_isNotProcessedBeforeDelay_andIsProcessedAfterDelay() throws InterruptedException {
        Long orderId = uniqueOrderId();
        when(pendingOrderCancellationService.tryExpirePendingOrder(orderId)).thenReturn(Optional.empty());

        pendingOrderQueueProducer.offer(orderId, 2, TimeUnit.SECONDS);

        // 지연(2초) 전(1초 시점)에는 아직 호출되지 않아야 한다
        Thread.sleep(1000);
        verify(pendingOrderCancellationService, times(0)).tryExpirePendingOrder(orderId);

        // 지연 후에는 컨슈머가 실제로 꺼내 처리를 시도한다 — 전체 스위트 실행 중에는 86개 Spring
        // 컨텍스트가 리소스를 다퉈 컨슈머 처리가 평소보다 느려질 수 있어 여유를 둔다.
        awaitUntil(Duration.ofSeconds(20),
                () -> verify(pendingOrderCancellationService, times(1)).tryExpirePendingOrder(orderId));
    }

    // ═══════════════════════════════════════════════════════════════
    // 2. 컨슈머는 개별 아이템 실패에도 죽지 않고 다음 아이템을 계속 처리한다
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("처리 중 예외가 발생해도 워커 스레드는 죽지 않고 다음 아이템을 계속 처리한다")
    void consumerSurvivesExceptionAndKeepsProcessingNextItem() {
        Long failingOrderId = uniqueOrderId();
        Long nextOrderId = uniqueOrderId();

        when(pendingOrderCancellationService.tryExpirePendingOrder(failingOrderId))
                .thenThrow(new RuntimeException("PG사 자체 오류(테스트)"));
        when(pendingOrderCancellationService.tryExpirePendingOrder(nextOrderId))
                .thenReturn(Optional.empty());

        pendingOrderQueueProducer.offer(failingOrderId, 1, TimeUnit.SECONDS);
        pendingOrderQueueProducer.offer(nextOrderId, 2, TimeUnit.SECONDS);

        // 전체 스위트 실행 중에는 86개 Spring 컨텍스트가 리소스를 다퉈 컨슈머 처리가 느려질 수 있다.
        awaitUntil(Duration.ofSeconds(20), () -> {
            verify(pendingOrderCancellationService, times(1)).tryExpirePendingOrder(failingOrderId);
            verify(pendingOrderCancellationService, times(1)).tryExpirePendingOrder(nextOrderId);
        });
    }

    // ═══════════════════════════════════════════════════════════════
    // 3. PortOne 서킷브레이커가 CLOSED가 아니면 처리하지 않고 재적재한다
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("서킷브레이커 OPEN 상태에서 만료되면 처리를 시도하지 않는다")
    void whenCircuitBreakerOpen_doesNotProcess() throws InterruptedException {
        Long orderId = uniqueOrderId();
        circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
                .transitionToOpenState();

        pendingOrderQueueProducer.offer(orderId, 1, TimeUnit.SECONDS);

        // 서킷브레이커가 열려있는 동안에는(만료 후에도) 처리를 시도하지 않고 재적재만 한다
        Thread.sleep(3000);
        verify(pendingOrderCancellationService, times(0)).tryExpirePendingOrder(orderId);
        assertThat(circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
                .getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    // ═══════════════════════════════════════════════════════════════
    // 4. Redisson delayed queue 재시작 동작 — 별도 큐로 Redisson 메커니즘 자체를 검증
    //
    // 앱 재시작을 흉내내기 위해, Spring이 관리하는 RedissonClient/컨슈머와 무관한 독립적인
    // RedissonClient A로 항목을 적재한 뒤 A를 shutdown()하고(재시작 = 기존 프로세스 종료),
    // 같은 Redis를 가리키는 새 RedissonClient B로 동일 큐를 다시 구독해 항목이 정상적으로
    // 소비 가능한지 확인한다. Spring이 관리하는 실제 컨슈머와 경합하지 않도록 프로덕션과
    // 다른 전용 큐 이름을 사용한다.
    // ═══════════════════════════════════════════════════════════════

    @Test
    @DisplayName("RedissonClient가 재생성돼도(앱 재시작 시뮬레이션) 기존에 offer된 항목이 새 클라이언트로 정상 소비된다")
    void offeredItemSurvivesRedissonClientRestart() throws InterruptedException {
        String restartTestQueueName = "pending-order:delay-queue:restart-test";

        RedissonClient clientA = newIndependentRedissonClient();
        try {
            RBlockingQueue<Long> blockingQueueA = clientA.getBlockingQueue(restartTestQueueName);
            RDelayedQueue<Long> delayedQueueA = clientA.getDelayedQueue(blockingQueueA);
            delayedQueueA.offer(42L, 2, TimeUnit.SECONDS);
            delayedQueueA.destroy();
        } finally {
            clientA.shutdown(); // "재시작" = 기존 프로세스(클라이언트) 종료
        }

        RedissonClient clientB = newIndependentRedissonClient();
        try {
            RBlockingQueue<Long> blockingQueueB = clientB.getBlockingQueue(restartTestQueueName);
            // 새 클라이언트가 getDelayedQueue()를 다시 호출하는 순간 mover가 재개되어,
            // 이미 만료된(또는 곧 만료될) 항목이 destination queue로 이동해 소비 가능해야 한다.
            clientB.getDelayedQueue(blockingQueueB);

            // 전체 스위트 실행 중에는 86개 Spring 컨텍스트가 리소스를 다퉈 mover 처리가 느려질 수 있다.
            Long polled = blockingQueueB.poll(20, TimeUnit.SECONDS);

            assertThat(polled).isEqualTo(42L);
        } finally {
            clientB.getKeys().delete(restartTestQueueName);
            clientB.shutdown();
        }
    }

    private RedissonClient newIndependentRedissonClient() {
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + redisHost + ":" + redisPort)
                .setPassword(redisPassword);
        return Redisson.create(config);
    }

    /**
     * Awaitility 없이 순수 Java로 polling — 타임아웃까지 100ms 간격으로 {@code assertion}을 재시도한다.
     * 마지막 실패는 그대로 던져 실패 원인을 남긴다.
     */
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
                    Thread.sleep(100);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new AssertionFailedError("대기 중 인터럽트", ie);
                }
            }
        } while (System.currentTimeMillis() < deadline);
        throw lastFailure;
    }
}
