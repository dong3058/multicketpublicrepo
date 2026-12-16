package com.yeogong.demo.util.aop;

import com.yeogong.demo.exception.RateLimitExceededException;
import com.yeogong.demo.util.annotation.RateLimited;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * {@link RateLimited} 처리 — {@link com.yeogong.demo.config.web.RateLimitConfig}가 제공하는
 * Redisson 기반 {@link ProxyManager}로 SpEL 키마다 독립된 분산 버킷을 만들고 토큰 1개를 소비한다.
 *
 * <p>{@link com.yeogong.demo.util.aop.DistributedLockAop}와 동일하게 SpEL로 메서드 파라미터를
 * 참조해 키를 뽑는 방식을 그대로 따른다 — 다만 락처럼 대기하지 않고, 버킷에 남은 토큰이 없으면
 * 즉시 {@link RateLimitExceededException}을 던진다(429로 매핑).</p>
 */
@Aspect
@Component
@Order(AopOrder.RATE_LIMIT)
@RequiredArgsConstructor
@Slf4j
public class RateLimitAop {

    private final ProxyManager<String> bucket4jProxyManager;

    @Around("@annotation(rateLimited)")
    public Object rateLimit(ProceedingJoinPoint joinPoint, RateLimited rateLimited) throws Throwable {

        String bucketKey = rateLimited.prefix() + evaluateSpEl(rateLimited.key(), joinPoint);

        Supplier<BucketConfiguration> configSupplier = () -> BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(rateLimited.capacity())
                        .refillGreedy(rateLimited.capacity(), Duration.ofSeconds(rateLimited.refillPeriodSeconds()))
                        .build())
                .build();

        Bucket bucket = bucket4jProxyManager.builder().build(bucketKey, configSupplier);

        if (!bucket.tryConsume(1)) {
            log.warn("요청 제한 초과 - key={}", bucketKey);
            throw new RateLimitExceededException("요청이 너무 많습니다. 잠시 후 다시 시도해주세요.");
        }

        log.debug("rate limit 통과 - key={}", bucketKey);
        return joinPoint.proceed();
    }

    /** {@link com.yeogong.demo.util.aop.DistributedLockAop#evaluateSpEl}과 동일한 방식. */
    private String evaluateSpEl(String expression, ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        String[] paramNames = new DefaultParameterNameDiscoverer().getParameterNames(method);
        Object[] args = joinPoint.getArgs();

        EvaluationContext context = new StandardEvaluationContext();
        if (paramNames != null) {
            for (int i = 0; i < paramNames.length; i++) {
                context.setVariable(paramNames[i], args[i]);
            }
        }

        return new SpelExpressionParser()
                .parseExpression(expression)
                .getValue(context, String.class);
    }
}
