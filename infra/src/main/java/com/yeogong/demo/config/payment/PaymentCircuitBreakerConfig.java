package com.yeogong.demo.config.payment;

import com.yeogong.demo.payment.exception.PgProviderFailureException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * PortOne 결제 API 호출({@link com.yeogong.demo.payment.service.PaymentClientService})을 보호하는
 * 서킷브레이커 설정.
 *
 * <p>실패로 집계할 예외는 {@link PgProviderFailureException}으로 좁혀둔다 — PG사(결제대행사 자체)가
 * 보고한 오류만 서킷브레이커를 연다. 타임아웃 등 그 외 PortOne 오류나
 * {@link com.yeogong.demo.payment.exception.PaymentRecordNotFoundException}처럼 정상 흐름에 가까운
 * 케이스는 실패로 집계하지 않는다. 분류 로직은
 * {@link com.yeogong.demo.payment.service.PaymentClientService#translate}에 있다.</p>
 *
 * <p>실패율 임계값·슬라이딩 윈도우 크기·open 유지 시간 등 나머지 값은 아직 튜닝된 수치가 없어
 * resilience4j 기본값을 그대로 쓴다.</p>
 */
@Configuration
public class PaymentCircuitBreakerConfig {

    public static final String PORTONE_CIRCUIT_BREAKER = "portOne";

    @Bean
    public CircuitBreakerRegistry circuitBreakerRegistry() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30L))
                .permittedNumberOfCallsInHalfOpenState(10)
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.TIME_BASED)
                .slidingWindowSize(20)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .recordExceptions(PgProviderFailureException.class)
                .build();
        return CircuitBreakerRegistry.of(config);
    }
}
