package com.yeogong.demo.payment.service;

import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * OrderStatusLock 단위 테스트 — 같은 주문 순차 처리, 다른 주문 병렬 처리, 대기 초과 거절, 기다리지 않는 시도, 키 삭제.
 */
class OrderStatusLockTest {

    @Test
    @DisplayName("같은 주문의 상태 변경 요청 N건이 동시에 들어와도 한 번에 1건만 실행되고, 끝나면 키가 지워진다")
    void sameOrder_runsSequentially_andKeyRemoved() throws Exception {
        OrderStatusLock lock = new OrderStatusLock(Duration.ofSeconds(10));
        int threadCount = 8;
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger maxInside = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                start.await();
                return lock.executeWithLock(1L, () -> {
                    int now = inside.incrementAndGet();
                    maxInside.accumulateAndGet(now, Math::max);
                    sleep(20);
                    inside.decrementAndGet();
                    return completed.incrementAndGet();
                });
            });
        }
        start.countDown();
        executor.shutdown();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(completed.get()).isEqualTo(threadCount);
        assertThat(maxInside.get()).as("동시에 임계 구역 안에 있던 요청 수").isEqualTo(1);
        assertThat(lock.activeKeyCount()).as("마지막 요청이 나가면 키가 지워져야 함").isZero();
    }

    @Test
    @DisplayName("다른 주문끼리는 서로 막지 않는다")
    void differentOrders_doNotBlockEachOther() throws Exception {
        OrderStatusLock lock = new OrderStatusLock(Duration.ofMillis(100));
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<String> first = executor.submit(() -> lock.executeWithLock(1L, () -> {
            firstEntered.countDown();
            await(releaseFirst);
            return "first";
        }));
        assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(lock.executeWithLock(2L, () -> "second")).isEqualTo("second");

        releaseFirst.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("first");
        executor.shutdown();
        assertThat(lock.activeKeyCount()).isZero();
    }

    @Test
    @DisplayName("대기 시간 안에 락을 못 잡으면 TicketException, 대기하던 요청이 나가도 키는 정리된다")
    void waitTimeout_throwsAndKeyCleaned() throws Exception {
        OrderStatusLock lock = new OrderStatusLock(Duration.ofMillis(100));
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> first = executor.submit(() -> lock.runWithLock(1L, () -> {
            firstEntered.countDown();
            await(releaseFirst);
        }));
        assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> lock.executeWithLock(1L, () -> "late"))
                .isInstanceOf(TicketException.class);

        releaseFirst.countDown();
        first.get(5, TimeUnit.SECONDS);
        executor.shutdown();
        assertThat(lock.activeKeyCount()).isZero();
    }

    @Test
    @DisplayName("tryExecuteWithLock — 다른 경로가 잡고 있으면 기다리지 않고 onNotAcquired 결과를 돌려준다")
    void tryExecute_returnsFallbackWhenHeld() throws Exception {
        OrderStatusLock lock = new OrderStatusLock(Duration.ofSeconds(10));
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> first = executor.submit(() -> lock.runWithLock(1L, () -> {
            firstEntered.countDown();
            await(releaseFirst);
        }));
        assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(lock.tryExecuteWithLock(1L, () -> "acquired", () -> "skipped")).isEqualTo("skipped");

        releaseFirst.countDown();
        first.get(5, TimeUnit.SECONDS);
        assertThat(lock.tryExecuteWithLock(1L, () -> "acquired", () -> "skipped")).isEqualTo("acquired");
        executor.shutdown();
        assertThat(lock.activeKeyCount()).isZero();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
