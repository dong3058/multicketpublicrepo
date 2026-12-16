package com.yeogong.demo.performance.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class KopisScheduler {


    private final JobLauncher jobLauncher;
    private final Job  kopisFetchJob;

    // @PostConstruct // 애플리케이션 기동 시에도 즉시 한 번 실행 — 매일 자정 스케줄과 별개로 기동 직후 최신화를 보장한다.
    // cron 값은 kopis.schedule-cron(= KOPIS_SCHEDULE_CRON 환경변수)으로 외부화돼 있다 — dev/prod
    // 서버의 .env에 서로 다른 값을 줘서 같은 KOPIS API를 같은 시각에 중복으로 두드리지 않게 한다.
    @Scheduled(cron = "${kopis.schedule-cron}")
    public void readyOnMessage() {
        try {
            log.info("kopis parsin start");
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis())
                    .addString("name", "kopisFetchJob")
                    .toJobParameters();
            jobLauncher.run(kopisFetchJob, params);
        } catch (Exception e) {
            log.error("kopis 데이터 batch 실행 실패: {}", e.getMessage());
        }
    }

}
