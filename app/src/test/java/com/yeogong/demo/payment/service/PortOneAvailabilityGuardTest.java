package com.yeogong.demo.payment.service;

import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.ticket.exception.TicketException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PortOneAvailabilityGuard 단위 테스트.
 *
 * <p>CLOSED/HALF_OPEN은 통과시키고 OPEN만 막아야 한다 — CLOSED만 허용하면 OPEN → HALF_OPEN
 * 자동 전환 이후에도 실시간 경로가 전부 막혀 breaker가 영원히 HALF_OPEN에 갇히는 버그가 있었다
 * (docs/TICKET_PURCHASE_FLOW_DEV.md §6-2-2 참고).</p>
 */
class PortOneAvailabilityGuardTest {

    private CircuitBreakerRegistry circuitBreakerRegistry;
    private PortOneAvailabilityGuard guard;

    @BeforeEach
    void setUp() {
        circuitBreakerRegistry = CircuitBreakerRegistry.ofDefaults();
        guard = new PortOneAvailabilityGuard(circuitBreakerRegistry);
    }

    private CircuitBreaker breaker() {
        return circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER);
    }

    @Test
    @DisplayName("CLOSED — 통과")
    void closed_passesThrough() {
        assertThatCode(() -> guard.assertAvailable()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("HALF_OPEN — 통과 (시험 호출이 나가야 CLOSED로 복구될 수 있음)")
    void halfOpen_passesThrough() {
        breaker().transitionToOpenState();
        breaker().transitionToHalfOpenState();

        assertThatCode(() -> guard.assertAvailable()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("OPEN — TicketException으로 즉시 실패")
    void open_throwsTicketException() {
        breaker().transitionToOpenState();

        assertThatThrownBy(() -> guard.assertAvailable())
                .isInstanceOf(TicketException.class)
                .hasMessageContaining("일시적으로 원활하지 않습니다");
    }

    @Test
    @DisplayName("OPEN → HALF_OPEN → CLOSED 전이 전 구간 동안 정확히 OPEN에서만 막힌다")
    void onlyOpenBlocks_acrossFullLifecycle() {
        assertThatCode(() -> guard.assertAvailable()).doesNotThrowAnyException(); // CLOSED

        breaker().transitionToOpenState();
        assertThatThrownBy(() -> guard.assertAvailable()).isInstanceOf(TicketException.class); // OPEN

        breaker().transitionToHalfOpenState();
        assertThatCode(() -> guard.assertAvailable()).doesNotThrowAnyException(); // HALF_OPEN

        breaker().transitionToClosedState();
        assertThatCode(() -> guard.assertAvailable()).doesNotThrowAnyException(); // CLOSED 복구
    }
}
