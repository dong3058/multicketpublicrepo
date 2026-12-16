package com.yeogong.demo.performance.overseas.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class TicketmasterScheduler {

    private final JobLauncher jobLauncher;
    @Qualifier("ticketmasterFetchJob")
    private final Job ticketmasterFetchJob;

    // KopisScheduler와 완전히 같은 kopis.schedule-cron(= KOPIS_SCHEDULE_CRON 환경변수)을 그대로
    // 재사용한다 — 두 배치를 한 변수로 같이 묶어서 제어하기로 함(서버별로 다르게 주면 KOPIS/
    // Ticketmaster 배치가 그 서버에서는 같은 시각에 함께 돈다).
    @Scheduled(cron = "${kopis.schedule-cron}")
    public void run() {
        try {
            log.info("Ticketmaster batch start");
            JobParameters params = new JobParametersBuilder()
                    .addLong("runId", System.currentTimeMillis())
                    .addString("name", "ticketmasterFetchJob")
                    .toJobParameters();
            jobLauncher.run(ticketmasterFetchJob, params);
        } catch (Exception e) {
            log.error("Ticketmaster batch 실행 실패: {}", e.getMessage());
        }
    }
}
