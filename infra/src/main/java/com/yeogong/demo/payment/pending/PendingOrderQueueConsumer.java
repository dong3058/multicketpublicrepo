package com.yeogong.demo.payment.pending;

import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.sentry.Sentry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * {@link PendingOrderQueueProducer}가 적재한 orderId를 지연 만료 시점에 꺼내 즉시 처리하는
 * 컨슈머 — PENDING 주문 만료 처리의 <b>메인 경로</b>다(안전망은
 * {@code payment.batch.PendingOrderScheduler}).
 *
 * <p>전용 스레드풀({@code pendingOrderQueueConsumerThread})에서 워커 N개가 각각
 * {@code blockingQueue.take()}로 무한 블로킹하며 대기한다. 개별 아이템 처리 중 발생하는 모든
 * 예외는 여기서 흡수한다 — 워커 스레드가 죽으면 안 되고(=메인 경로 전체가 멈춤), 흡수된 실패는
 * DB가 여전히 PENDING이므로 안전망 배치가 뒤늦게 다시 잡아낸다(스킵/실패를 각자 흡수하고
 * 계속 진행한다는 점에서 배치의 skipLimit+SkipListener와 동등한 시맨틱).</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingOrderQueueConsumer implements SmartLifecycle {

    /** 컨슈머 워커 스레드 수 — {@code pendingOrderQueueConsumerThread}의 corePoolSize와 일치시킨다. */
    private static final int WORKER_COUNT = 2;
    /** 서킷브레이커가 CLOSED가 아닐 때 재적재할 지연 시간. */
    private static final long RETRY_DELAY_MINUTES = 1L;

    private final RedissonClient redissonClient;
    private final PendingOrderCancellationService pendingOrderCancellationService;
    private final PendingOrderQueueProducer pendingOrderQueueProducer;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    /**
     * 필드명을 빈 이름({@code pendingOrderQueueConsumerThread})과 일부러 일치시킨다 — Lombok
     * {@code @RequiredArgsConstructor}가 생성한 생성자 파라미터에는 이 {@link Qualifier} 애노테이션이
     * 그대로 복사되지 않는다({@code lombok.config}에 {@code lombok.copyableAnnotations}로 등록돼 있지
     * 않음). 따라서 실제 빈 결정은 Spring의 이름 기반 폴백(파라미터명=빈 이름)에 의존하게 되는데,
     * 필드명이 {@code consumerThread}처럼 빈 이름과 다르면 동일 타입의 다른
     * {@code ThreadPoolTaskExecutor} 빈들({@code asyncSendThread}, {@code batchPartitionThread})과
     * 충돌해 {@code NoUniqueBeanDefinitionException}이 발생한다(이 저장소의 다른
     * {@code @Qualifier} 사용처들도 전부 필드명=빈 이름으로 맞춰 이 폴백에 암묵적으로 의존하고 있다).
     */
    @Qualifier("pendingOrderQueueConsumerThread")
    private final ThreadPoolTaskExecutor pendingOrderQueueConsumerThread;

    private volatile boolean running = false;
    private RBlockingQueue<Long> blockingQueue;

    @Override
    public void start() {
        blockingQueue = redissonClient.getBlockingQueue(PendingOrderQueueProducer.QUEUE_NAME);
        running = true;
        for (int i = 0; i < WORKER_COUNT; i++) {
            pendingOrderQueueConsumerThread.execute(this::runLoop);
        }
        log.info("[PendingOrderQueue] 컨슈머 시작 — workerCount={}", WORKER_COUNT);
    }

    @Override
    public void stop() {
        running = false;
        // take()에 블로킹 중인 워커 스레드를 인터럽트한다(shutdown()의 기본 동작 —
        // waitForTasksToCompleteOnShutdown=false라 내부적으로 shutdownNow()를 호출한다).
        pendingOrderQueueConsumerThread.shutdown();
        log.info("[PendingOrderQueue] 컨슈머 종료");
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void runLoop() {
        while (running) {
            Long orderId;
            try {
                orderId = blockingQueue.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.info("[PendingOrderQueue] 워커 스레드 종료(인터럽트)");
                return;
            }

            try {
                processOne(orderId);
            } catch (Exception e) {
                // 개별 아이템 실패로 워커 스레드가 죽으면 안 된다 — 로그+Sentry만 남기고 계속 진행한다.
                // 여기서 예외가 났다는 건 DB 확정까지 끝내지 못했다는 뜻이라 주문은 여전히 PENDING으로
                // 남고, 1시간 뒤 안전망 배치(PendingOrderScheduler)가 다시 잡아낸다.
                log.error("[PendingOrderQueue] 처리 실패 — 안전망 배치에 위임, orderId={}, reason={}",
                        orderId, e.getMessage(), e);
                Sentry.captureException(e);
            }
        }
    }

    private void processOne(Long orderId) {
        // 배치 Job-launch 게이트(PendingOrderScheduler)와 동등한 역할 — 다만 여기는 상시 실행되는
        // 컨슈머라 Job 단위가 아니라 아이템 단위로 매번 확인한다. PortOne이 죽어있는 상태에서
        // 계속 취소를 시도해봐야 실패만 쌓이므로, 짧은 지연으로 재적재하고 다음 아이템으로 넘어간다.
        CircuitBreaker.State state = circuitBreakerRegistry
                .circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
                .getState();
        if (state != CircuitBreaker.State.CLOSED) {
            log.warn("[PendingOrderQueue] PortOne 서킷브레이커가 CLOSED 아님 — 재적재, orderId={}, state={}",
                    orderId, state);
            pendingOrderQueueProducer.offer(orderId, RETRY_DELAY_MINUTES, TimeUnit.MINUTES);
            return;
        }

        pendingOrderCancellationService.tryExpirePendingOrder(orderId);
    }
}
