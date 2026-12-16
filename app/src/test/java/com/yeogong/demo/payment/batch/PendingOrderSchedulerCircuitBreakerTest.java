package com.yeogong.demo.payment.batch;

import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.launch.JobLauncher;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * PendingOrderScheduler의 서킷브레이커 Job-launch 게이트 검증.
 *
 * <p>배치 게이트는 PortOneAvailabilityGuard(실시간 경로)와 달리 CLOSED일 때만 Job을 실행한다 —
 * HALF_OPEN의 제한된 시험 호출은 실시간 트래픽에 양보한다는 의도적 설계다
 * (docs/TICKET_PURCHASE_FLOW_DEV.md §6-2-1 참고).</p>
 */
@ExtendWith(MockitoExtension.class)
class PendingOrderSchedulerCircuitBreakerTest {

    @Mock private JobLauncher jobLauncher;
    @Mock private Job pendingOrderFailJob;

    private CircuitBreakerRegistry circuitBreakerRegistry;
    private PendingOrderScheduler scheduler;

    @BeforeEach
    void setUp() {
        circuitBreakerRegistry = CircuitBreakerRegistry.ofDefaults();
        scheduler = new PendingOrderScheduler(jobLauncher, circuitBreakerRegistry, pendingOrderFailJob);
    }

    private CircuitBreaker breaker() {
        return circuitBreakerRegistry.circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER);
    }

    @Test
    @DisplayName("CLOSED — Job을 정상적으로 launch한다")
    void closed_launchesJob() throws Exception {
        scheduler.runPendingOrderFailJob();

        verify(jobLauncher, times(1)).run(eq(pendingOrderFailJob), any(JobParameters.class));
    }

    @Test
    @DisplayName("OPEN — Job launch 자체를 하지 않는다")
    void open_skipsJobLaunch() {
        breaker().transitionToOpenState();

        scheduler.runPendingOrderFailJob();

        verifyNoInteractions(jobLauncher);
    }

    @Test
    @DisplayName("HALF_OPEN — 배치는 여전히 launch하지 않는다 (실시간 트래픽에 양보)")
    void halfOpen_stillSkipsJobLaunch() {
        breaker().transitionToOpenState();
        breaker().transitionToHalfOpenState();

        scheduler.runPendingOrderFailJob();

        verifyNoInteractions(jobLauncher);
    }
}
