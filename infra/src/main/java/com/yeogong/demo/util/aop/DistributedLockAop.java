package com.yeogong.demo.util.aop;

import com.yeogong.demo.payment.dto.PaymentException;
import com.yeogong.demo.util.annotation.DistributedLock;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.aspectj.lang.reflect.MethodSignature;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;

@Aspect
@Component
@Order(AopOrder.DISTRIBUTED_LOCK)
@RequiredArgsConstructor
@Slf4j
public class DistributedLockAop {

    private static final String LEGACY_LOCK_PREFIX = "lock:";
    private final RedissonClient redissonClient;

    @Around("@annotation(distributedLock)")
    public Object lock(ProceedingJoinPoint joinPoint, DistributedLock distributedLock) throws Throwable {

        String lockKey = resolveLockKey(distributedLock, joinPoint);
        RLock lock = redissonClient.getLock(lockKey);

        log.debug("분산락 획득 시도 - key={}", lockKey);

        if (distributedLock.waitTime() < 0) {
            // -1: 무한 대기 — Redisson watchdog이 30초마다 TTL 자동 갱신
            lock.lock();
        } else {
            boolean acquired = lock.tryLock(
                    distributedLock.waitTime(),
                    distributedLock.leaseTime(),
                    distributedLock.timeUnit()
            );
            if (!acquired) {
                log.warn("분산락 획득 실패 (타임아웃) - key={}", lockKey);
                throw new PaymentException("결제실패");
            }
        }

        log.debug("분산락 획득 완료 - key={}", lockKey);
        try {
            return joinPoint.proceed();
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
                log.debug("분산락 해제 완료 - key={}", lockKey);
            }
        }
    }

    /**
     * 락 키를 결정한다.
     * <ul>
     *   <li>key() SpEL이 지정된 경우: prefix + SpEL 평가 결과</li>
     *   <li>key()가 비어 있는 경우: 기존 방식 (HTTP Idempotency-Key 헤더)</li>
     * </ul>
     */
    private String resolveLockKey(DistributedLock distributedLock, ProceedingJoinPoint joinPoint) {
        if (!distributedLock.key().isEmpty()) {
            String evaluated = evaluateSpEl(distributedLock.key(), joinPoint);
            return distributedLock.prefix() + evaluated;
        }
        // 기존 방식: HTTP 헤더
        HttpServletRequest request = ((ServletRequestAttributes)
                RequestContextHolder.currentRequestAttributes()).getRequest();
        return LEGACY_LOCK_PREFIX + request.getHeader("Idempotency-Key");
    }

    /**
     * SpEL 표현식을 메서드 파라미터 컨텍스트 기준으로 평가한다.
     * 예) "#request.orderId" → request 파라미터의 orderId 필드 값
     */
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
