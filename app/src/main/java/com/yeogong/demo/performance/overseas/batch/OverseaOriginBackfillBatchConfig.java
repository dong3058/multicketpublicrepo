package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestTemplate;

/** 해외 공연 원본 메타데이터 백필 Job. 한 공연씩 순서대로 처리하면 되므로 파티셔닝 없이 Tasklet 하나로 돈다. */
@Configuration
@RequiredArgsConstructor
public class OverseaOriginBackfillBatchConfig {

    // Discovery API의 초당 호출 한도 안에 들도록 초당 4건으로 제한한다.
    private static final long REQUEST_INTERVAL_MILLIS = 250L;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final OverseaPerformanceRepository overseaPerformanceRepository;

    @Value("${discovery.apikey}")
    private String apiKey;

    @Value("${discovery.base-url}")
    private String baseUrl;

    @Bean
    public Job overseaOriginBackfillJob() {
        return new JobBuilder("overseaOriginBackfillJob", jobRepository)
                .start(overseaOriginBackfillStep())
                .build();
    }

    @Bean
    public Step overseaOriginBackfillStep() {
        return new StepBuilder("overseaOriginBackfillStep", jobRepository)
                .tasklet(overseaOriginBackfillTasklet(), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public OverseaOriginBackfillTasklet overseaOriginBackfillTasklet() {
        return new OverseaOriginBackfillTasklet(restTemplate, objectMapper, baseUrl, apiKey,
                overseaPerformanceRepository, REQUEST_INTERVAL_MILLIS);
    }
}
