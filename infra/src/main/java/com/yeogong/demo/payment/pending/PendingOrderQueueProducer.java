package com.yeogong.demo.payment.pending;

import com.yeogong.demo.payment.port.PendingOrderQueue;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * PENDING 주문 만료 처리(메인 경로)를 위한 Redisson delayed queue producer.
 *
 * <p>주문 생성 직후(유료 주문만) {@link #offer(Long)}로 orderId를 10분 지연으로 적재한다.
 * 지연이 만료되면 Redisson이 내부적으로 destination인 {@link #QUEUE_NAME} blocking queue로
 * 항목을 옮기고, {@link PendingOrderQueueConsumer}가 그걸 꺼내 처리한다.</p>
 *
 * <p>이 클래스는 delayed queue에 적재만 한다 — 실제 취소/실패 처리는
 * {@link PendingOrderCancellationService}가 담당하고, DB 스캔 기반 안전망은
 * {@code payment.batch.PendingOrderScheduler}가 별도로 담당한다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingOrderQueueProducer implements PendingOrderQueue {

    /** {@link PendingOrderQueueConsumer}가 동일한 이름으로 구독하는 blocking queue. */
    static final String QUEUE_NAME = "pending-order:delay-queue";

    private static final long DEFAULT_DELAY_MINUTES = 10L;

    private final RedissonClient redissonClient;

    private RBlockingQueue<Long> blockingQueue;
    private RDelayedQueue<Long> delayedQueue;

    @PostConstruct
    void init() {
        blockingQueue = redissonClient.getBlockingQueue(QUEUE_NAME);
        delayedQueue = redissonClient.getDelayedQueue(blockingQueue);
    }

    /** 기본 지연(10분)으로 orderId를 적재한다. */
    @Override
    public void offer(Long orderId) {
        offer(orderId, DEFAULT_DELAY_MINUTES, TimeUnit.MINUTES);
    }

    /**
     * 지정한 지연으로 orderId를 적재한다 — 테스트에서 초 단위로 짧게 넣거나,
     * 컨슈머가 서킷브레이커 OPEN 시 짧은 지연으로 재적재(retry)할 때 사용한다.
     */
    @Override
    public void offer(Long orderId, long delay, TimeUnit unit) {
        delayedQueue.offer(orderId, delay, unit);
        log.debug("[PendingOrderQueue] 적재 완료 — orderId={}, delay={}{}", orderId, delay, unit);
    }

    @PreDestroy
    void shutdown() {
        if (delayedQueue != null) {
            delayedQueue.destroy();
        }
    }
}
