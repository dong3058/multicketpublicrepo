package com.yeogong.demo.kopisrest.batch;

import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * (일회성, 사용 후 삭제) 운영 전송 시작 시점에 KOPIS 전송 파이프라인을 기동 직후 한 번 돌린다 —
 * 일단위(어제: ticketList + dailysumList) → 월단위(전월: monthlysumList) 순서.
 *
 * <p>스케줄러({@link KopisSendScheduler})와 같은 조건({@code KOPISREST_SCHEDULE_ENABLED}, 미설정이면 켜짐)으로만
 * 등록되고, {@code dev} 프로파일(dev/운영 서버)에서만 돈다 — 테스트 컨텍스트에서는 등록되지 않는다.
 * 기동을 막지 않도록 별도 가상 스레드에서 실행한다.</p>
 *
 * <p>이 클래스가 남아 있는 동안은 재기동할 때마다 다시 돈다. 같은 날 다시 돌아도 이미 SENT인 스테이징 항목은
 * 다시 보내지 않고, 집계는 이미 스테이징된 파티션을 건너뛰므로 중복 전송은 되지 않는다. 확인이 끝나면 삭제한다.</p>
 */
@Slf4j
@Component
@Profile("dev")
@ConditionalOnProperty(prefix = "kopisrest", name = "schedule-enabled", havingValue = "true", matchIfMissing = true)
public class KopisSendOnceRunner implements ApplicationRunner {

    private static final String TAG = "[KopisSendOnce]";

    private final JobLauncher jobLauncher;
    private final Job kopisDailyJob;
    private final Job kopisMonthlyJob;

    public KopisSendOnceRunner(JobLauncher jobLauncher,
                               @Qualifier("kopisDailyJob") Job kopisDailyJob,
                               @Qualifier("kopisMonthlyJob") Job kopisMonthlyJob) {
        this.jobLauncher = jobLauncher;
        this.kopisDailyJob = kopisDailyJob;
        this.kopisMonthlyJob = kopisMonthlyJob;
    }

    @Override
    public void run(ApplicationArguments args) {
        Thread.ofVirtual().name("kopis-send-once").start(() -> {
            log.info("{} 기동 시 1회 KOPIS 전송 시작 — 일단위(어제) → 월단위(전월)", TAG);
            boolean dailyOk = runJob(kopisDailyJob);
            boolean monthlyOk = runJob(kopisMonthlyJob);
            log.info("{} 기동 시 1회 KOPIS 전송 종료 — daily={}, monthly={}",
                    TAG, dailyOk ? "성공" : "실패", monthlyOk ? "성공" : "실패");
        });
    }

    private boolean runJob(Job job) {
        long startedAt = System.currentTimeMillis();
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", startedAt) // 스케줄 실행과 겹치지 않는 새 JobInstance
                    .toJobParameters();
            log.info("{} {} 실행 — runId={}", TAG, job.getName(), startedAt);
            JobExecution execution = jobLauncher.run(job, params);

            Object target = execution.getExecutionContext().containsKey("targetDate")
                    ? execution.getExecutionContext().get("targetDate")
                    : execution.getExecutionContext().get("targetMonth");
            log.info("{} {} 완료 — jobExecutionId={}, target={}, status={}, exitCode={}, 소요={}ms",
                    TAG, job.getName(), execution.getId(), target, execution.getStatus(),
                    execution.getExitStatus().getExitCode(), System.currentTimeMillis() - startedAt);
            for (StepExecution step : execution.getStepExecutions()) {
                log.info("{}   step={}, status={}, read={}, write={}, commit={}, rollback={}, exit={}",
                        TAG, step.getStepName(), step.getStatus(), step.getReadCount(), step.getWriteCount(),
                        step.getCommitCount(), step.getRollbackCount(), step.getExitStatus().getExitDescription());
            }
            for (Throwable failure : execution.getAllFailureExceptions()) {
                log.error("{} {} 실패 원인 — {}", TAG, job.getName(), failure.getMessage(), failure);
            }
            return execution.getStatus().name().equals("COMPLETED");
        } catch (Exception e) {
            log.error("{} {} 실행 실패 — reason={}", TAG, job.getName(), e.getMessage(), e);
            return false;
        }
    }
}
