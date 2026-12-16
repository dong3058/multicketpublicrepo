package com.yeogong.demo.util.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 메서드 단위 분산 rate limit. {@link com.yeogong.demo.util.aop.RateLimitAop}가 Bucket4j +
 * Redisson 기반 버킷으로 처리한다.
 *
 * <p>{@code key()}로 지정한 SpEL 표현식 평가값(예: 인증된 회원 ID)마다 독립된 버킷을 생성한다 —
 * 즉 유저별/리소스별로 따로 제한된다. capacity/refillPeriodSeconds는 "refillPeriodSeconds 동안
 * 최대 capacity건 허용, 그 시간 동안 균등하게(greedy) 리필"되는 토큰 버킷 정책이다.</p>
 *
 * <pre>{@code
 * @RateLimited(key = "#member.id", prefix = "ratelimit:order:confirm:", capacity = 5, refillPeriodSeconds = 10)
 * public PaymentConfirmResponse confirm(...) { ... }
 * }</pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimited {

    /** 버킷 키 SpEL 표현식 (예: "#member.id", "#request.orderId"). 메서드 파라미터를 이름으로 참조한다. */
    String key();

    /** 버킷 키 프리픽스. 최종 Redis 키 = prefix() + key() 평가값. */
    String prefix() default "ratelimit:";

    /** 버킷 최대 용량 — 순간적으로 허용되는 최대 요청 수. */
    long capacity();

    /** capacity만큼이 다시 채워지는 데 걸리는 시간(초) — greedy refill. */
    long refillPeriodSeconds();
}
