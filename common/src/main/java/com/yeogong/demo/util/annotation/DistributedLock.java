package com.yeogong.demo.util.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface DistributedLock {

    /**
     * 락 키 SpEL 표현식 (예: "#request.orderId").
     * 비어 있으면 HTTP Idempotency-Key 헤더를 락 키로 사용한다.
     */
    String key() default "";

    /**
     * 락 키 프리픽스. key()가 지정된 경우에만 적용된다.
     * 예) "confirm:order:" → 최종 락 키 = "confirm:order:{orderId}"
     */
    String prefix() default "lock:";

    /**
     * 락 획득 대기 시간.
     * -1이면 락을 획득할 때까지 무한 대기 (Redisson watchdog 자동 갱신).
     * 0 이상이면 해당 시간 동안만 대기 후 실패 처리.
     */
    long waitTime() default -1L;

    /**
     * 락 유지 시간 (waitTime >= 0 일 때만 적용).
     * waitTime == -1 이면 Redisson watchdog이 자동 갱신하므로 이 값은 무시된다.
     */
    long leaseTime() default 15L;

    TimeUnit timeUnit() default TimeUnit.SECONDS;
}
