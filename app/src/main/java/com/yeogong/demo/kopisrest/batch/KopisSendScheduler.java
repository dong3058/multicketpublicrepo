package com.yeogong.demo.kopisrest.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * kopisrest 전송 배치 스케줄러 — "해당일자 다음날 00시" 규칙 그대로다.
 *
 * <p>일단위: 매일 00:00에 "어제" 데이터를 보낸다(16일 데이터는 17일 00시에 나가는 식 — 별도 분기가
 * 아니라 이 규칙 자체의 결과다). 월단위: 매월 1일 00:00에 "전월" 데이터를 보낸다(8월 데이터는 9월
 * 1일 00시).</p>
 *
 * <p>{@code kopisrest.schedule-enabled}(환경변수 {@code KOPISREST_SCHEDULE_ENABLED})가 false면 빈 자체를 등록하지
 * 않아 두 스케줄이 모두 꺼진다 — dev/운영이 같은 application-dev 프로파일을 쓰므로 서버별 .env로만 구분한다
 * (dev 서버는 false). 값이 없으면 켜진다. Job 빈은 이 값과 무관하게 남는다.</p>
 */
@Component
@ConditionalOnProperty(prefix = "kopisrest", name = "schedule-enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class KopisSendScheduler {

    private final JobLauncher jobLauncher;

    @Qualifier("kopisDailyJob")
    private final Job kopisDailyJob;

    @Qualifier("kopisMonthlyJob")
    private final Job kopisMonthlyJob;

    @Scheduled(cron = "0 0 0 * * *")
    public void runKopisDailyJob() {
        run("KopisDailyBatch", kopisDailyJob);
    }

    @Scheduled(cron = "0 0 0 1 * *")
    public void runKopisMonthlyJob() {
        run("KopisMonthlyBatch", kopisMonthlyJob);
    }

    private void run(String name, Job job) {
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis()) // 동일 파라미터 재실행 거부 방지
                    .toJobParameters();
            log.info("[{}] 배치 시작 — runId={}", name, params.getLong("runId"));
            jobLauncher.run(job, params);
        } catch (Exception e) {
            log.error("[{}] 배치 실행 실패 — reason={}", name, e.getMessage(), e);
        }
    }
}
