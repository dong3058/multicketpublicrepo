package com.yeogong.demo.payment.batch;

import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 1시간마다 PENDING 주문 만료 배치를 실행하는 스케줄러.
 *
 * <p>Redis(Redisson) delayed queue(메인 경로 — {@code payment.pending.PendingOrderQueueProducer}/
 * {@code PendingOrderQueueConsumer})가 주문 생성 10분 후 즉시 처리하므로, 이 배치는 그 경로가
 * 놓친 것만 뒤늦게 잡아내는 <b>안전망</b>이다. 실행 주기: 매 정각 (cron: {@code 0 0 * * * *})</p>
 *
 * <p>{@code runId}로 매 실행마다 고유한 JobParameters를 생성하여
 * Spring Batch가 동일 파라미터의 재실행을 거부하는 문제를 방지한다.</p>
 *
 * <p>Job을 실제로 launch하기 전에 {@link PaymentCircuitBreakerConfig#PORTONE_CIRCUIT_BREAKER}
 * 서킷브레이커 상태를 확인해, CLOSED가 아니면(PortOne 장애로 OPEN/HALF_OPEN 등) 이번 회차는
 * 통째로 건너뛴다 — PortOne이 이미 죽어있는 걸 아는 상태에서 파티션·아이템 단위로 계속 찔러보며
 * skipLimit만 소모할 이유가 없기 때문이다. 이 게이트를 통과해 Job이 시작된 뒤의 개별 아이템 실패는
 * 기존과 동일하게 {@code pendingOrderWorkerStep}의 skipLimit(10)에 맡긴다 — 배치 내부 로직 자체는
 * 서킷브레이커를 알지 못한다.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PendingOrderScheduler {

    private final JobLauncher jobLauncher;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    @Qualifier("pendingOrderFailJob")
    private final Job pendingOrderFailJob;

    /**
     * 매 정각에 실행된다.
     * cutoff(기준 시각)는 Job 내부 Listener에서 {@code now() - 1시간}으로 결정된다.
     */
    // master 브랜치 병합 전용 — 병합 전까지는 주석 처리
    // @Scheduled(cron = "0 0 * * * *")
    public void runPendingOrderFailJob() {
        CircuitBreaker circuitBreaker = circuitBreakerRegistry
                .circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER);
        CircuitBreaker.State state = circuitBreaker.getState();
        if (state != CircuitBreaker.State.CLOSED) {
            log.warn("[PendingOrderBatch] PortOne 서킷브레이커가 CLOSED 상태가 아니라 배치 실행을 건너뜁니다 — state={}", state);
            return;
        }

        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis()) // 중복 실행 방지
                    .toJobParameters();

            log.info("[PendingOrderBatch] 배치 시작 — runId={}", params.getLong("runId"));
            jobLauncher.run(pendingOrderFailJob, params);

        } catch (Exception e) {
            log.error("[PendingOrderBatch] 배치 실행 실패 — reason={}", e.getMessage(), e);
        }
    }
}
