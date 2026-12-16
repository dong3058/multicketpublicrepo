package com.yeogong.demo.config.batch;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;

@Configuration
public class ThreadConfig {

    @Bean
    public TaskExecutor asyncSendThread(){
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(12);
        executor.setThreadNamePrefix("async-");
        executor.initialize();
        return executor;
    }

    @Bean
    public TaskExecutor s3TaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(10);
        executor.setMaxPoolSize(50);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("s3-async-");
        executor.initialize();
        return executor;
    }

    /**
     * Spring Batch 파티션 Step 전용 공용 스레드풀 — KOPIS 동기화, Ticketmaster 동기화, PENDING 주문
     * 만료, 정산 자동 생성 배치가 모두 이 풀 하나를 공유한다. 예전에는 배치마다
     * {@code kopisThread}/{@code orderBatchThread}/{@code settlementBatchThread} 등으로
     * 풀이 나뉘어 있었는데, 배치별로 스레드가 겹치지 않고 유휴 상태로 흩어져 있었을 뿐 실제로 격리해야
     * 할 이유가 없어 하나로 합쳤다.
     *
     * <p>모든 배치의 gridSize는 4로 동일하다.</p>
     *
     * <p><b>corePoolSize = 16</b> — 매일 반복되는 배치들의 gridSize 합. KopisScheduler
     * ("0 0 0 * * *"), SettlementScheduler("0 0 0 * * *"), TicketmasterScheduler("0 30 0 * * *"),
     * {@code PendingOrderScheduler}("0 0 * * * *" — Redis delayed queue 메인 경로의 안전망으로
     * 매 정각 실행)까지 넷 다 "매일 일어날 수 있는" 배치라 4×4=16을 core로 항상 즉시 대기시켜둔다.</p>
     *
     * <p><b>maxPoolSize = 20</b> — 위 4개 배치가 동시에 파티션 워커를 요청하는 경우(16)에 여유분을 둔 값.</p>
     *
     * <p>queueCapacity = 0(SynchronousQueue 효과)이라 corePoolSize를 넘는 순간 큐잉 대신 즉시
     * maxPoolSize까지 스레드를 늘려 배정한다 — 파티션 워커는 짧게 쓰고 버리는 용도라 큐잉으로 지연시킬
     * 이유가 없다.</p>
     */
    @Bean
    public TaskExecutor batchPartitionThread() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(20);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("batch-partition-");
        executor.initialize();
        return executor;
    }

    /**
     * {@code @Scheduled} 트리거 전용 스레드풀 — 이 빈이 없으면 Spring Boot가 기본으로 만드는
     * 단일 스레드(pool size 1) {@code TaskScheduler}를 그대로 쓰게 되는데, {@link #batchPartitionThread()}는
     * 배치 "내부" 파티션 워커용일 뿐 {@code @Scheduled} 메서드를 깨우는 트리거 스레드와는 전혀 별개다.
     *
     * <p>단일 스레드로는 KopisScheduler/SettlementScheduler/TicketmasterScheduler/PendingOrderScheduler/
     * OutboxPollingScheduler/AutoCompleteRedisService/PerformanceSeasonSyncScheduler
     * 전부가 같은 트리거 스레드 하나를 공유한다. 이 메서드들은 내부에서
     * {@code JobLauncher.run()}(기본 구현은 동기/blocking)이나 외부 API 호출(KOPIS 등, 타임아웃
     * 미설정)을 거치는데, 그중 단 하나라도 응답 없이 멈추면 그 순간부터 트리거 스레드 자체가
     * 영원히 막혀버려 "그 날 이후로 아무 배치도 안 돈다"는 증상(예외 로그조차 안 남음)으로 이어진다.</p>
     *
     * <p>poolSize = 8 — 위에 나열한 스케줄러 개수(8)와 같게 잡아, 자정(00:00:00)에 여러 개가
     * 동시에 트리거되는 최악의 경우에도 서로 대기열에 묶이지 않고 각자 스레드를 받는다.</p>
     */
    @Bean
    public TaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(8);
        scheduler.setThreadNamePrefix("scheduler-");
        scheduler.initialize();
        return scheduler;
    }

    /**
     * {@code PendingOrderQueueConsumer} 전용 스레드풀 — Redis(Redisson) delayed queue에서
     * {@code RBlockingQueue.take()}로 무한 블로킹하며 대기하는 장기 실행 워커들이다.
     *
     * <p>{@link #batchPartitionThread()}는 "짧게 쓰고 버리는" 파티션 워커 전용(코멘트 참고)이라
     * 이 장기 blocking 루프를 같이 넣으면 그 풀의 사이징 근거가 깨진다 — 별도 풀로 분리한다.</p>
     *
     * <p>corePoolSize = maxPoolSize = 2 — 워커 수만큼만 필요하고, 짧은 태스크가 아니라 큐잉 대상도
     * 아니므로 queueCapacity는 의미가 없다(각 워커가 자신의 while 루프를 영구 점유).</p>
     *
     * <p>다른 풀과 달리 반환 타입을 {@link TaskExecutor}가 아닌 구체 타입 {@link ThreadPoolTaskExecutor}로
     * 노출한다 — {@code PendingOrderQueueConsumer.stop()}이 {@code shutdown()}(내부적으로
     * {@code shutdownNow()} — {@code waitForTasksToCompleteOnShutdown} 기본값 false)을 직접 호출해
     * {@code RBlockingQueue.take()}에 블로킹 중인 워커 스레드를 인터럽트해야 하기 때문이다.</p>
     */
    @Bean
    public ThreadPoolTaskExecutor pendingOrderQueueConsumerThread() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setThreadNamePrefix("pending-order-queue-");
        executor.initialize();
        return executor;
    }
}
