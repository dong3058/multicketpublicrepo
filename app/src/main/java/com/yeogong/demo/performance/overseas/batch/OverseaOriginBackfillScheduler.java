package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 백필 대상이 남아 있으면 Job을 실행한다. 일일 호출 한도에 걸려 중단되면 다음 날 이어가도록 기동 시점 외에 매일도
 * 확인하며, 대상이 없어지면 조회 한 번으로 끝난다.
 */
// 대상 백필이 끝나 비활성화 — 다시 돌려야 하면 @Component를 주석 해제.
// @Component
@Slf4j
@RequiredArgsConstructor
public class OverseaOriginBackfillScheduler {

    private final JobLauncher jobLauncher;
    private final Job overseaOriginBackfillJob;
    private final OverseaPerformanceRepository overseaPerformanceRepository;

    private final AtomicBoolean running = new AtomicBoolean(false);

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 30 4 * * *")
    public void runIfNeeded() {
        if (!overseaPerformanceRepository.existsByOriginSyncedAtIsNull()) return;
        if (!running.compareAndSet(false, true)) return;

        // JobLauncher.run()은 끝날 때까지 호출 스레드를 잡는다. 오래 걸리는 Job이 스케줄러 스레드나 기동 흐름을 막지
        // 않도록 전용 스레드에서 돌린다. batchPartitionThread는 짧은 파티션 작업용이라 쓰지 않는다.
        Thread thread = new Thread(this::launch, "oversea-origin-backfill");
        thread.setDaemon(true);
        thread.start();
    }

    private void launch() {
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis())
                    .toJobParameters();
            JobExecution execution = jobLauncher.run(overseaOriginBackfillJob, params);
            log.info("[OverseaOriginBackfill] Job 종료 — status={}", execution.getStatus());
        } catch (Exception e) {
            log.error("[OverseaOriginBackfill] Job 실행 실패: {}", e.getMessage(), e);
        } finally {
            running.set(false);
        }
    }
}
