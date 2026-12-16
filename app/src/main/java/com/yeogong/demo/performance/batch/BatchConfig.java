package com.yeogong.demo.performance.batch;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Genre;
import com.yeogong.demo.performance.festival.service.FestivalGroupingService;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceJdbcRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.core.SkipListener;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.JobScope;
import org.springframework.batch.core.configuration.annotation.StepScope;

import org.springframework.batch.core.job.builder.JobBuilder;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class BatchConfig {

    private static final int GRID_SIZE = 4;
    private static final int CHUNK_SIZE = 50;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final RestTemplate restTemplate;
    private final PerformanceRepository performanceRepository;
    private final PerformanceJdbcRepository performanceJdbcRepository;
    private final AdvancePerformanceRepository advancePerformanceRepository;
    private final GenreRepository genreRepository;
    private final KopisApiRateLimiter kopisApiRateLimiter;
    private final FestivalGroupingService festivalGroupingService;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;
    private final XmlMapper xmlMapper = XmlMapper.builder().build();

    @Value("${kopis.key}")
    private String serviceKey;

    @Value("${kopis.base-url}")
    private String baseUrl;

    // ────────────────────────────── Job ──────────────────────────────


    @Bean
    public Job kopisFetchJob() {
        return new JobBuilder("kopisFetchJob", jobRepository)
                .start(playFetchStep())
                .next(musicalFetchStep())
                .next(kidsFetchStep())
                // 클래식/국악/대중음악/무용/서커스·마술/복합 장르 전용 Step은 뺐다. 다만 남은 Step(예: 축제) 응답에 이런 장르가
                // 섞여 오면 장르 연결은 그대로 저장하되 genre_association.blocked = true로 들어가고, 조회는 blocked = false인
                // 연결만 본다(genre/CollectedGenrePolicy).
                .next(festivalFetchStep())
                .next(detailManagerStep())
                .next(festivalGroupStep())
                .listener(KopisJobListener())
                .build();
    }

    /**
     * 재시작(restart) 시에는 최초 실행에서 저장된 schedulerRunAt/stdate/eddate를 그대로 유지한다 —
     * 매번 무조건 재계산하면 같은 JobInstance를 재시작해도 최초 실행과 다른 시각 기준을 참조하게 된다.
     *
     * <p>stdate/eddate는 "오늘 ~ 오늘+31일"(미래 시점, 공연 예정작까지 수집) 범위를 담는다 — KOPIS
     * 공식 API 가이드상 한 번의 호출에서 stdate~eddate는 최대 31일까지만 허용되므로, 그 상한에 맞춰
     * 한 번의 호출로 끝나는 범위만 쓴다.</p>
     */
    @Bean
    public JobExecutionListener KopisJobListener() {
        return new JobExecutionListener() {
            @Override
            public void beforeJob(JobExecution jobExecution) {
                ExecutionContext context = jobExecution.getExecutionContext();
                if (context.containsKey("schedulerRunAt")) {
                    log.info("[KopisBatch] Job 재시작 — 최초 실행의 schedulerRunAt={} 유지", context.get("schedulerRunAt"));
                    return;
                }
                LocalDateTime schedulerRunAt = LocalDateTime.now();
                context.put("schedulerRunAt", schedulerRunAt);
                context.put("stdate", DateTimeFormatter.ofPattern("yyyyMMdd")
                        .format(schedulerRunAt));
                context.put("eddate", DateTimeFormatter.ofPattern("yyyyMMdd")
                        .format(schedulerRunAt.plusDays(31L)));
                log.info("[KopisBatch] Job 시작(최초) — schedulerRunAt={}", schedulerRunAt);
            }
        };
    }

    // ────────────────────────── Step 1: 목록 수집 - 연극(AAAA) / 뮤지컬(GGGA) / 아동(kidstate=Y) ──────────────────────────
    //
    // 카테고리당 상한이 KopisFetchTasklet.ROWS(20)건이라 파티셔닝 없이 한 번의 API 호출 + upsert로 충분하다
    // — Tasklet 하나가 reader/processor/writer 역할을 전부 겸한다.

    @Bean
    public Step playFetchStep() {
        return new StepBuilder("playFetchStep", jobRepository)
                .tasklet(playFetchTasklet(null, null, null), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public KopisFetchTasklet playFetchTasklet(
            @Value("#{jobExecutionContext['stdate']}") String stdate,
            @Value("#{jobExecutionContext['eddate']}") String eddate,
            @Value("#{jobExecutionContext['schedulerRunAt']}") LocalDateTime schedulerRunAt
    ) {
        return new KopisFetchTasklet(restTemplate, xmlMapper, baseUrl, "/pblprfr", serviceKey,
                stdate, eddate, Genre.AAAA.name(), null, schedulerRunAt, performanceRepository, performanceJdbcRepository, genreRepository, kopisApiRateLimiter);
    }

    @Bean
    public Step musicalFetchStep() {
        return new StepBuilder("musicalFetchStep", jobRepository)
                .tasklet(musicalFetchTasklet(null, null, null), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public KopisFetchTasklet musicalFetchTasklet(
            @Value("#{jobExecutionContext['stdate']}") String stdate,
            @Value("#{jobExecutionContext['eddate']}") String eddate,
            @Value("#{jobExecutionContext['schedulerRunAt']}") LocalDateTime schedulerRunAt
    ) {
        return new KopisFetchTasklet(restTemplate, xmlMapper, baseUrl, "/pblprfr", serviceKey,
                stdate, eddate, Genre.GGGA.name(), null, schedulerRunAt, performanceRepository, performanceJdbcRepository, genreRepository, kopisApiRateLimiter);
    }

    @Bean
    public Step kidsFetchStep() {
        return new StepBuilder("kidsFetchStep", jobRepository)
                .tasklet(kidsFetchTasklet(null, null, null), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public KopisFetchTasklet kidsFetchTasklet(
            @Value("#{jobExecutionContext['stdate']}") String stdate,
            @Value("#{jobExecutionContext['eddate']}") String eddate,
            @Value("#{jobExecutionContext['schedulerRunAt']}") LocalDateTime schedulerRunAt
    ) {
        return new KopisFetchTasklet(restTemplate, xmlMapper, baseUrl, "/pblprfr", serviceKey,
                stdate, eddate, null, "Y", schedulerRunAt, performanceRepository, performanceJdbcRepository, genreRepository, kopisApiRateLimiter);
    }

    /** 축제 공연 목록 수집 Step — 장르 구분 없이 KOPIS 축제 목록(/prffest)을 그대로 가져온다. */
    private Step festivalFetchStep() {
        return new StepBuilder("festivalFetchStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    ExecutionContext ctx = chunkContext.getStepContext().getStepExecution()
                            .getJobExecution().getExecutionContext();
                    return new KopisFetchTasklet(restTemplate, xmlMapper, baseUrl, "/prffest", serviceKey,
                            ctx.getString("stdate"), ctx.getString("eddate"), null, null,
                            (LocalDateTime) ctx.get("schedulerRunAt"), performanceRepository,
                            performanceJdbcRepository, genreRepository, kopisApiRateLimiter)
                            .execute(contribution, chunkContext);
                }, transactionManager)
                .build();
    }

    // ────────────────────────── Step 3: 축제 묶음 재계산 ──────────────────────────

    /** 연극제·축제 탭 카드 재계산 — 목록·상세 수집이 끝난 공연명·기간·포스터로 축제 공연을 다시 묶는다. */
    private Step festivalGroupStep() {
        return new StepBuilder("festivalGroupStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    LocalDateTime schedulerRunAt = (LocalDateTime) chunkContext.getStepContext().getStepExecution()
                            .getJobExecution().getExecutionContext().get("schedulerRunAt");
                    festivalGroupingService.regroup(schedulerRunAt.toLocalDate());
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ────────────────────────── Step 2: 상세 업데이트 - JPA UPDATE ──────────────────────────

    @Bean
    public Step detailManagerStep() {
        return new StepBuilder("detailManagerStep", jobRepository)
                .partitioner("detailWorkerStep", dbPerformancePartitioner(null))
                .step(detailWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public DbPerformancePartitioner dbPerformancePartitioner(
            @Value("#{jobExecutionContext['schedulerRunAt']}") LocalDateTime schedulerRunAt
    ) {
        return new DbPerformancePartitioner(advancePerformanceRepository, GRID_SIZE, schedulerRunAt);
    }

    // KOPIS WAF가 레이트리밋을 지키고 있어도 가끔(간헐적으로) 상세조회 한 건을 차단(400 "Request Blocked")할 수
    // 있다는 게 실제 운영 로그로 확인됐다. 차단된 공연은 5초 → 10초 지수 백오프로 최대 2번 더 시도하고(총 3회),
    // 그래도 막히면 그 공연만 건너뛴다 — 예전엔 건너뛰기가 없어 재시도가 바닥나면 "Non-skippable exception in
    // recoverer"로 파티션 전체가 실패했다. 건너뛴 공연은 이번 실행에서 상세만 갱신되지 않고 다음 수집 때 다시 시도된다.
    private static final int DETAIL_RETRY_LIMIT = 3;
    private static final long DETAIL_RETRY_INITIAL_BACKOFF_MILLIS = 5_000L;
    private static final long DETAIL_RETRY_MAX_BACKOFF_MILLIS = 10_000L;
    // 파티션 하나에서 WAF 차단이 이만큼 쌓이면 IP 단위 차단일 가능성이 커서 계속 두드리지 않고 파티션을 실패시킨다.
    private static final int DETAIL_SKIP_LIMIT = 10;

    @Bean
    public Step detailWorkerStep() {
        ExponentialBackOffPolicy backOffPolicy = new ExponentialBackOffPolicy();
        backOffPolicy.setInitialInterval(DETAIL_RETRY_INITIAL_BACKOFF_MILLIS);
        backOffPolicy.setMultiplier(2.0);
        backOffPolicy.setMaxInterval(DETAIL_RETRY_MAX_BACKOFF_MILLIS);

        return new StepBuilder("detailWorkerStep", jobRepository)
                .<Long, Performance>chunk(CHUNK_SIZE, transactionManager)
                .reader(kopisDetailItemReader(0L, 0L, null))
                .processor(new KopisDetailItemProcessor(restTemplate, xmlMapper, baseUrl, serviceKey, performanceRepository, kopisApiRateLimiter, genreRepository))
                .writer(chunk -> performanceRepository.saveAll(chunk.getItems()))
                .faultTolerant()
                .retry(HttpClientErrorException.BadRequest.class)
                .retryLimit(DETAIL_RETRY_LIMIT)
                .backOffPolicy(backOffPolicy)
                .skip(HttpClientErrorException.BadRequest.class)
                .skipLimit(DETAIL_SKIP_LIMIT)
                .listener(new SkipListener<Long, Performance>() {
                    @Override
                    public void onSkipInProcess(Long performanceId, Throwable t) {
                        log.warn("[kopisFetchJob] KOPIS 상세조회 차단으로 건너뜀 — performanceId={}, reason={}",
                                performanceId, t.getMessage());
                    }
                })
                .build();
    }

    @Bean
    @StepScope
    public KopisDetailItemReader kopisDetailItemReader(
            @Value("#{stepExecutionContext['offset']}") Long offset,
            @Value("#{stepExecutionContext['limit']}") Long limit,
            @Value("#{jobExecutionContext['schedulerRunAt']}") LocalDateTime schedulerRunAt
    ) {
        return new KopisDetailItemReader(offset, limit, schedulerRunAt,advancePerformanceRepository);
    }
}
