package com.yeogong.demo.payment.port;

import java.util.concurrent.TimeUnit;

/**
 * 결제 대기(PENDING) 주문 만료 예약 큐(RabbitMQ 지연 큐).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code PendingOrderQueueProducer}이다.</p>
 */
public interface PendingOrderQueue {

    void offer(Long orderId);

    void offer(Long orderId, long delay, TimeUnit unit);
}
