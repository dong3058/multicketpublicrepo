package com.yeogong.demo.ticket.service;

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
 * MemberPurchaseLock 단위 테스트 — 같은 회원 순차 처리, 다른 회원 병렬 처리, 대기 초과 거절, 키 삭제.
 */
class MemberPurchaseLockTest {

    @Test
    @DisplayName("같은 회원 요청 N건이 동시에 들어와도 임계 구역에는 한 번에 1건만 들어가고, 끝나면 키가 지워진다")
    void sameMember_runsSequentially_andKeyRemoved() throws Exception {
        MemberPurchaseLock lock = new MemberPurchaseLock(Duration.ofSeconds(10));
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
    @DisplayName("다른 회원끼리는 서로 막지 않는다")
    void differentMembers_doNotBlockEachOther() throws Exception {
        MemberPurchaseLock lock = new MemberPurchaseLock(Duration.ofMillis(100));
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<String> first = executor.submit(() -> lock.executeWithLock(1L, () -> {
            firstEntered.countDown();
            await(releaseFirst);
            return "first";
        }));
        assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();

        // 회원 1이 락을 쥐고 있는 동안 회원 2는 대기 없이 바로 들어간다
        assertThat(lock.executeWithLock(2L, () -> "second")).isEqualTo("second");

        releaseFirst.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("first");
        executor.shutdown();
        assertThat(lock.activeKeyCount()).isZero();
    }

    @Test
    @DisplayName("대기 시간 안에 락을 못 잡으면 TicketException, 대기하던 요청이 나가도 키는 정리된다")
    void waitTimeout_throwsTicketException_andKeyCleanedUp() throws Exception {
        MemberPurchaseLock lock = new MemberPurchaseLock(Duration.ofMillis(100));
        CountDownLatch holderEntered = new CountDownLatch(1);
        CountDownLatch releaseHolder = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Object> holder = executor.submit(() -> lock.executeWithLock(1L, () -> {
            holderEntered.countDown();
            await(releaseHolder);
            return null;
        }));
        assertThat(holderEntered.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> lock.executeWithLock(1L, () -> "never"))
                .isInstanceOf(TicketException.class)
                .hasMessageContaining("이미 처리 중인 예매 요청이 있습니다");
        // 거절된 요청은 빠졌지만 락을 쥔 요청이 남아 있으므로 키는 유지된다
        assertThat(lock.activeKeyCount()).isEqualTo(1);

        releaseHolder.countDown();
        holder.get(5, TimeUnit.SECONDS);
        executor.shutdown();
        assertThat(lock.activeKeyCount()).isZero();
    }

    @Test
    @DisplayName("작업이 예외를 던져도 락이 풀리고 키가 지워져, 같은 회원의 다음 요청이 바로 들어간다")
    void taskThrows_lockReleasedAndKeyRemoved() {
        MemberPurchaseLock lock = new MemberPurchaseLock(Duration.ofMillis(100));

        assertThatThrownBy(() -> lock.executeWithLock(1L, () -> {
            throw new TicketException("잔여 티켓이 부족합니다.");
        })).isInstanceOf(TicketException.class).hasMessageContaining("잔여 티켓이 부족합니다");

        assertThat(lock.activeKeyCount()).isZero();
        assertThat(lock.executeWithLock(1L, () -> "next")).isEqualTo("next");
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
