package com.yeogong.demo.redis.service;

import com.yeogong.demo.util.lock.DistributedLockExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * {@link DistributedLockExecutor}의 Redisson 구현. 두 메서드 모두 leaseTime을 주지 않아(-1) Redisson watchdog이
 * 작업이 끝날 때까지 락을 자동 연장하고, 작업이 끝나면(예외 포함) 현재 스레드가 잡고 있는 경우에만 푼다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedissonLockExecutor implements DistributedLockExecutor {

    private final RedissonClient redissonClient;

    @Override
    public void runWithLock(String key, Runnable task) {
        RLock lock = redissonClient.getLock(key);
        lock.lock();
        try {
            task.run();
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    @Override
    public <T> T tryRunWithLock(String key, Supplier<T> task, Supplier<T> onNotAcquired) {
        RLock lock = redissonClient.getLock(key);
        boolean acquired;
        try {
            // waitTime=0 → 기다리지 않고 바로 실패 가능(non-blocking), leaseTime=-1 → watchdog 자동 갱신.
            acquired = lock.tryLock(0, -1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[Lock] 락 획득 중 인터럽트 — 스킵, key={}", key);
            return onNotAcquired.get();
        }
        if (!acquired) {
            return onNotAcquired.get();
        }
        try {
            return task.get();
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
