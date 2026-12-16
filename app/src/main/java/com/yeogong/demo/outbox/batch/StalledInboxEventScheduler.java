package com.yeogong.demo.outbox.batch;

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
 * 매일 03시에 멈춘 inbox 정리 배치({@link StalledInboxEventBatchConfig})를 실행한다. 처리권이 만료된 RECEIVED를 타입과
 * 관계없이 FAILED로 바꿔 관리자 목록에 올린다. {@code runId}로 매 실행마다 고유한 JobParameters를 만들어, 같은 파라미터의
 * 재실행을 Spring Batch가 거부하지 않게 한다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class StalledInboxEventScheduler {

    private final JobLauncher jobLauncher;

    @Qualifier("stalledInboxEventJob")
    private final Job stalledInboxEventJob;

    @Scheduled(cron = "0 0 3 * * *")
    public void run() {
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis())
                    .toJobParameters();
            log.info("[StalledInboxBatch] 배치 시작 — runId={}", params.getLong("runId"));
            jobLauncher.run(stalledInboxEventJob, params);
        } catch (Exception e) {
            log.error("[StalledInboxBatch] 배치 실행 실패 - 다음 실행에서 다시 고른다: {}", e.getMessage(), e);
        }
    }
}
