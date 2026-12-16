package com.yeogong.demo.util.lock;

import java.util.function.Supplier;

/**
 * 키 단위 분산락 안에서 작업을 실행한다. 락은 작업이 끝나면(예외 포함) 항상 풀린다.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code RedissonLockExecutor}이다. 메서드에 붙이는
 * {@code @DistributedLock}과 달리 락을 잡지 못했을 때의 처리를 호출부가 직접 정해야 하는 곳에서 쓴다.</p>
 */
public interface DistributedLockExecutor {

    /** 락을 얻을 때까지 기다린 뒤 실행한다. 락은 작업이 끝날 때까지 자동으로 연장된다. */
    void runWithLock(String key, Runnable task);

    /**
     * 락을 기다리지 않고 바로 시도한다. 얻으면 {@code task}, 다른 곳이 이미 잡고 있거나 시도 중 인터럽트되면
     * {@code onNotAcquired}의 결과를 돌려준다.
     */
    <T> T tryRunWithLock(String key, Supplier<T> task, Supplier<T> onNotAcquired);
}
