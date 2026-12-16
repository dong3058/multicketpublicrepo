package com.yeogong.demo.settlement.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
@Slf4j
public class SettlementScheduler {

    private final JobLauncher jobLauncher;

    @Qualifier("settlementGenerationJob")
    private final Job settlementGenerationJob;

    // 매일 자정 실행 — 시즌 종료를 기다리지 않고 기준 시각까지 지난 미정산 회차를 정산한다.
    // 기준 시각(referenceDateTime)은 여기서 한 번만 뜨고 job parameter로 넘겨, Step들이 동일한 값을
    // 참조하게 한다 — 재실행 시에도 이 값을 고정해서 넘기면 최초 실행과 동일하게 재현된다.
    // master 브랜치 병합 전용 — 병합 전까지는 주석 처리
    // @Scheduled(cron = "0 0 0 * * *")
    public void run() {
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis())
                    .addString(SettlementBatchConfig.JOB_PARAM_REFERENCE_DATE_TIME, LocalDateTime.now().toString())
                    .toJobParameters();
            log.info("[SettlementBatch] 배치 시작 — runId={}, referenceDateTime={}",
                    params.getLong("runId"),
                    params.getString(SettlementBatchConfig.JOB_PARAM_REFERENCE_DATE_TIME));
            jobLauncher.run(settlementGenerationJob, params);
        } catch (Exception e) {
            log.error("[SettlementBatch] 배치 실행 실패: {}", e.getMessage(), e);
        }
    }
}
