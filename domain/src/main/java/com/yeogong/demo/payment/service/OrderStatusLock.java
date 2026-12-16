package com.yeogong.demo.payment.service;

import com.yeogong.demo.ticket.exception.TicketException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 주문 단위 상태 변경 락 — 같은 주문의 상태를 바꾸는 경로(사용자 confirm·cancel, 관리자 환불, PortOne 웹훅,
 * PENDING 만료)를 한 번에 하나씩 순차 처리한다.
 *
 * <p><b>키는 항상 orderId</b> — 예전에는 사용자 confirm·cancel이 요청의 paymentId로, 나머지 경로가 orderId로
 * 락을 잡아 같은 주문인데도 키가 달라 서로를 막지 못했다. 사용자 경로도 paymentId로 orderId를 먼저 찾은 뒤
 * 이 락을 잡는다.</p>
 *
 * <p><b>단일 인스턴스 전제</b> — {@link com.yeogong.demo.ticket.service.MemberPurchaseLock}과 같이 락이 JVM
 * 메모리에만 있다. 인스턴스가 2대 이상이면(블루-그린 전환 중 겹치는 시간 포함) 서로 다른 인스턴스로 들어온 같은
 * 주문의 요청은 막지 못한다. 그 경우의 최종 방어선은 {@link PaymentTransactionService}의 조건부 상태 UPDATE다.</p>
 *
 * <p><b>키 삭제</b> — 락을 쓰는(대기 중 포함) 요청 수를 참조 카운트로 세고 마지막 요청이 나갈 때 키를 지운다.
 * 증가·감소·삭제를 모두 {@code compute}(키 단위 원자 연산) 안에서 해, 다른 요청이 락 객체를 막 꺼낸 순간 키가
 * 지워져 같은 주문에 락이 두 개 생기는 경쟁이 없다.</p>
 */
@Component
@Slf4j
public class OrderStatusLock {

    /**
     * 앞선 처리가 끝나기를 기다리는 최대 시간. 락 안에서 PortOne API(결제 확정·조회·취소)를 부르므로 예매 락보다
     * 넉넉히 잡는다. 넘기면 요청을 거절하고, 웹훅은 PortOne이 다시 보낸다.
     */
    private static final Duration DEFAULT_WAIT_TIME = Duration.ofSeconds(30);

    private final ConcurrentHashMap<Long, LockEntry> locks = new ConcurrentHashMap<>();
    private final Duration waitTime;

    public OrderStatusLock() {
        this(DEFAULT_WAIT_TIME);
    }

    OrderStatusLock(Duration waitTime) {
        this.waitTime = waitTime;
    }

    /**
     * 주문 락을 잡을 때까지(최대 대기 시간) 기다린 뒤 task를 실행한다.
     *
     * @throws TicketException 대기 시간 안에 락을 잡지 못했거나 대기 중 인터럽트된 경우
     */
    public <T> T executeWithLock(Long orderId, Supplier<T> task) {
        LockEntry entry = retain(orderId);
        try {
            boolean acquired;
            try {
                acquired = entry.lock.tryLock(waitTime.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TicketException("주문 처리가 중단되었습니다. 다시 시도해주세요.");
            }
            if (!acquired) {
                log.warn("주문 락 대기 시간 초과 - orderId={}", orderId);
                throw new TicketException("같은 주문을 처리 중인 요청이 있습니다. 잠시 후 다시 시도해주세요.");
            }
            try {
                return task.get();
            } finally {
                entry.lock.unlock();
            }
        } finally {
            release(orderId);
        }
    }

    /** {@link #executeWithLock}의 반환값 없는 형태. */
    public void runWithLock(Long orderId, Runnable task) {
        executeWithLock(orderId, () -> {
            task.run();
            return null;
        });
    }

    /**
     * 기다리지 않고 락을 시도한다. 잡으면 task, 다른 경로가 이미 잡고 있으면 onNotAcquired의 결과를 돌려준다.
     */
    public <T> T tryExecuteWithLock(Long orderId, Supplier<T> task, Supplier<T> onNotAcquired) {
        LockEntry entry = retain(orderId);
        try {
            if (!entry.lock.tryLock()) {
                return onNotAcquired.get();
            }
            try {
                return task.get();
            } finally {
                entry.lock.unlock();
            }
        } finally {
            release(orderId);
        }
    }

    /** 현재 남아 있는 주문 키 수 — 키 삭제 검증용. */
    int activeKeyCount() {
        return locks.size();
    }

    private LockEntry retain(Long orderId) {
        return locks.compute(orderId, (id, existing) -> {
            LockEntry entry = existing != null ? existing : new LockEntry();
            entry.refCount++;
            return entry;
        });
    }

    private void release(Long orderId) {
        locks.computeIfPresent(orderId, (id, entry) -> {
            entry.refCount--;
            return entry.refCount == 0 ? null : entry;
        });
    }

    /** refCount는 compute 람다 안(키 단위로 직렬화됨)에서만 읽고 쓴다. */
    private static final class LockEntry {
        private final ReentrantLock lock = new ReentrantLock();
        private int refCount;
    }
}
