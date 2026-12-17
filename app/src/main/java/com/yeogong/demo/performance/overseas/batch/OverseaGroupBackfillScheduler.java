package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 애플리케이션 기동 완료 시 한 번, 공연 묶음 백필 대상이 남아 있으면 Job을 실행한다
 * (OverseaGroupBackfillJdbcRepository.needsBackfill). 배포 직후 기동 때 기존 회차·즐겨찾기를 옮긴다. 상세 API를 부르는
 * 마지막 단계는 실행당 상한·호출 한도에 걸리면 멈추고 다음 기동 때 이어가며, 대상이 없어지면 조회 한 번으로 끝난다.
 */
// 임시 비활성화 — 기동 완료 시 묶음 이관 대상이 남아 있으면 overseaGroupBackfillJob을 돌리던 이 트리거를 껐다.
// Job 빈(OverseaGroupBackfillBatchConfig)은 그대로라 다시 켜면 남은 대상부터 이어서 돈다.
// 다시 돌리려면 @Component 주석을 해제한다(OverseaOriginBackfillScheduler와 같은 방식).
// @Component
@Slf4j
@RequiredArgsConstructor
public class OverseaGroupBackfillScheduler {

    private final JobLauncher jobLauncher;
    private final Job overseaGroupBackfillJob;
    private final OverseaGroupBackfillJdbcRepository overseaGroupBackfillJdbcRepository;

    private final AtomicBoolean running = new AtomicBoolean(false);

    @EventListener(ApplicationReadyEvent.class)
    public void runIfNeeded() {
        // 묶음 이관 대상이 있을 때만 돈다 — 이관이 끝나면 다음 기동부터는 이 조회 한 번으로 끝난다. 상세 미수집 회차만
        // 남은 경우는 수집 Job의 상세 단계가 이어서 채우므로 이 Job을 다시 띄우지 않는다.
        if (!overseaGroupBackfillJdbcRepository.needsBackfill()) return;
        if (!running.compareAndSet(false, true)) return;

        // JobLauncher.run()은 끝날 때까지 호출 스레드를 잡는다. 오래 걸리는 Job이 스케줄러 스레드나 기동 흐름을 막지
        // 않도록 전용 스레드에서 돌린다.
        Thread thread = new Thread(this::launch, "oversea-group-backfill");
        thread.setDaemon(true);
        thread.start();
    }

    private void launch() {
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis())
                    .toJobParameters();
            JobExecution execution = jobLauncher.run(overseaGroupBackfillJob, params);
            log.info("[OverseaGroupBackfill] Job 종료 — status={}", execution.getStatus());
        } catch (Exception e) {
            log.error("[OverseaGroupBackfill] Job 실행 실패: {}", e.getMessage(), e);
        } finally {
            running.set(false);
        }
    }
}
