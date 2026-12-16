package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.favorite.repository.FavoriteRepository;
import com.yeogong.demo.config.batch.MinMaxIdPartitioner;
import com.yeogong.demo.performance.overseas.domain.ArtsTheatreGenre;
import com.yeogong.demo.performance.overseas.domain.ArtsTheatreSegment;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.JobScope;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.database.JdbcPagingItemReader;
import org.springframework.batch.item.database.Order;
import org.springframework.batch.item.database.PagingQueryProvider;
import org.springframework.batch.item.database.builder.JdbcPagingItemReaderBuilder;
import org.springframework.batch.item.database.support.SqlPagingQueryProviderFactoryBean;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestTemplate;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class TicketmasterBatchConfig {

    private static final int DETAIL_GRID_SIZE = 4;
    private static final int DETAIL_CHUNK_SIZE = 20;
    private static final int GROUP_GRID_SIZE = 4;
    private static final int GROUP_CHUNK_SIZE = 100;
    private static final int FETCH_WINDOW_MONTHS = 6;
    // 화면의 국가 필터(CountryTag)가 US/GB/EU로 나뉘어 그 국가들만 따로 받는다. 나머지 국가는 ETC라 수집하지 않는다.
    static final List<CountryCode> FETCH_COUNTRIES = Stream.concat(
            Stream.of(CountryCode.US, CountryCode.GB), CountryCode.EU_COUNTRIES.stream()).toList();
    // dev·prod가 같은 키의 하루 5,000회를 나눠 쓴다 — 서버당 하루 2,500회 안쪽으로 맞춘다. 목록 수집은 최대 108회
    // (9개국 × 6개월 × 2쪽, 구간당 100건), 상세는 한 번 실행에 이 건수까지만 부르고 남은 회차는 다음 날 이어서 채운다.
    // 평소에는 서버당 하루 최대 108 + 1,200 = 1,308회다. 배포 직후 기동 때 한 번 도는 묶음 백필
    // (OverseaGroupBackfillBatchConfig, 기존 회차 수만큼 최대 2,000회)이 같은 날 겹치면 그날만 더 쓴다.
    private static final int DETAIL_MAX_PER_RUN = 1200;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final OverseaPerformanceRepository overseaPerformanceRepository;
    private final OverseaPerformanceJdbcRepository overseaPerformanceJdbcRepository;
    private final OverseaPerformanceGroupRepository overseaPerformanceGroupRepository;
    private final OverseaPerformanceGroupJdbcRepository overseaPerformanceGroupJdbcRepository;
    private final FavoriteRepository favoriteRepository;
    private final OverseaGroupRefreshSkipListener overseaGroupRefreshSkipListener;
    private final DataSource dataSource;
    private final TicketmasterApiRateLimiter ticketmasterApiRateLimiter;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;

    @Value("${discovery.apikey}")
    private String apiKey;

    @Value("${discovery.base-url}")
    private String baseUrl;

    // ────────────────────────────── Job ──────────────────────────────

    @Bean
    public Job ticketmasterFetchJob() {
        return new JobBuilder("ticketmasterFetchJob", jobRepository)
                .start(ticketmasterFetchStep())
                .next(ticketmasterDetailManagerStep())
                // 대표 회차(오늘 이후 가장 가까운 회차)가 날마다 바뀌므로 신규 수집이 없어도 매번 전체 묶음을 다시
                // 계산한다. 상세 단계가 채운 국가·공연장·날짜를 카드에 옮겨야 해서 상세 단계 뒤에 둔다.
                .next(ticketmasterGroupCreateStep())
                .next(ticketmasterGroupRefreshManagerStep())
                .next(ticketmasterGroupCleanupStep())
                .listener(ticketmasterJobListener())
                .build();
    }

    /**
     * 재시작(restart) 시에는 최초 실행에서 저장된 schedulerRunAt/startDateTime/endDateTime을 그대로
     * 유지한다 — 매번 무조건 재계산하면 같은 JobInstance를 재시작해도 최초 실행과 다른 시각 기준을
     * 참조하게 된다.
     */
    @Bean
    public JobExecutionListener ticketmasterJobListener() {
        return new JobExecutionListener() {
            private static final DateTimeFormatter ISO_FMT =
                    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

            @Override
            public void beforeJob(JobExecution jobExecution) {
                ExecutionContext context = jobExecution.getExecutionContext();
                if (context.containsKey("schedulerRunAt")) {
                    log.info("[TicketmasterBatch] Job 재시작 — 최초 실행의 schedulerRunAt={} 유지", context.get("schedulerRunAt"));
                    return;
                }
                LocalDateTime schedulerRunAt = LocalDateTime.now();
                LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
                context.put("schedulerRunAt", schedulerRunAt);
                // Ticketmaster의 startDateTime/endDateTime은 공연 시작 시각 기준 필터다 — 과거 구간으로
                // 조회하면 이미 끝난 공연만 쌓이므로, 예매 대상이 되는 앞으로의 공연을 수집한다.
                context.put("startDateTime", ISO_FMT.format(nowUtc));
                context.put("endDateTime", ISO_FMT.format(nowUtc.plusMonths(FETCH_WINDOW_MONTHS)));
                log.info("[TicketmasterBatch] Job 시작(최초) — schedulerRunAt={}", schedulerRunAt);
            }
        };
    }

    // ────────────────────────── Step 1: 목록 수집 (Tasklet) ──────────────────────────

    @Bean
    public Step ticketmasterFetchStep() {
        return new StepBuilder("ticketmasterFetchStep", jobRepository)
                .tasklet(ticketmasterFetchTasklet(null, null), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public TicketmasterFetchTasklet ticketmasterFetchTasklet(
            @Value("#{jobExecutionContext['startDateTime']}") String startDateTime,
            @Value("#{jobExecutionContext['endDateTime']}") String endDateTime
    ) {
        String genreId = ArtsTheatreGenre.THEATRE.getId() + "," + ArtsTheatreGenre.CHILDRENS_THEATRE.getId();

        return new TicketmasterFetchTasklet(
                restTemplate, objectMapper, baseUrl, apiKey,
                startDateTime, endDateTime,
                ArtsTheatreSegment.ARTS_AND_THEATRE.getId(),
                genreId,
                FETCH_COUNTRIES,
                ticketmasterApiRateLimiter,
                overseaPerformanceRepository,
                overseaPerformanceJdbcRepository
        );
    }

    // ────────────────────────── Step 2: 상세 수집 (Partitioned Batch) ──────────────────────────

    @Bean
    public Step ticketmasterDetailManagerStep() {
        return new StepBuilder("ticketmasterDetailManagerStep", jobRepository)
                .partitioner("ticketmasterDetailWorkerStep", overseaDbPartitioner())
                .step(ticketmasterDetailWorkerStep())
                .gridSize(DETAIL_GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public OverseaDbPartitioner overseaDbPartitioner() {
        return new OverseaDbPartitioner(overseaPerformanceRepository, DETAIL_GRID_SIZE, DETAIL_MAX_PER_RUN);
    }

    @Bean
    public Step ticketmasterDetailWorkerStep() {
        return new StepBuilder("ticketmasterDetailWorkerStep", jobRepository)
                .<Long, OverseaPerformance>chunk(DETAIL_CHUNK_SIZE, transactionManager)
                .reader(ticketmasterDetailItemReader(0L, 0L))
                .processor(new TicketmasterDetailItemProcessor(restTemplate, objectMapper, baseUrl, apiKey,
                        overseaPerformanceRepository, ticketmasterApiRateLimiter))
                .writer(chunk -> overseaPerformanceRepository.saveAll(chunk.getItems()))
                .build();
    }

    @Bean
    @StepScope
    public TicketmasterDetailItemReader ticketmasterDetailItemReader(
            @Value("#{stepExecutionContext['offset']}") Long offset,
            @Value("#{stepExecutionContext['limit']}") Long limit
    ) {
        return new TicketmasterDetailItemReader(offset, limit, overseaPerformanceRepository);
    }

    // ────────────────────────── Step 3: 공연 묶음 생성 (Tasklet) ──────────────────────────

    // 회차의 group_key 중 묶음이 없는 것을 먼저 한 번에 만든다. 그래야 Step 4를 묶음 id 구간으로 나눌 수 있고,
    // 파티션끼리 같은 키의 묶음을 동시에 만들 일이 없다. 이미 묶음이 있는 키는 건드리지 않는다.
    @Bean
    public Step ticketmasterGroupCreateStep() {
        return new StepBuilder("ticketmasterGroupCreateStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    int created = overseaPerformanceGroupJdbcRepository.insertMissingGroups();
                    log.info("[TicketmasterBatch] 공연 묶음 생성 {}개", created);
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ────────────────────────── Step 4: 공연 묶음 재계산 (Partitioned Batch) ──────────────────────────

    @Bean
    public Step ticketmasterGroupRefreshManagerStep() {
        return new StepBuilder("ticketmasterGroupRefreshManagerStep", jobRepository)
                .partitioner("ticketmasterGroupRefreshWorkerStep", ticketmasterGroupPartitioner())
                .step(ticketmasterGroupRefreshWorkerStep())
                .gridSize(GROUP_GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    // 전체 묶음을 id 구간으로 나눈다. 묶음 하나는 한 파티션에만 배정되고, 그 묶음의 회차(같은 group_key)도 그
    // 파티션에서만 읽힌다.
    @Bean
    @JobScope
    public Partitioner ticketmasterGroupPartitioner() {
        return new MinMaxIdPartitioner(
                new JdbcTemplate(dataSource), GROUP_GRID_SIZE,
                "SELECT MIN(id), MAX(id) FROM oversea_performance_group",
                new Object[]{},
                "ticketmasterGroupPartition");
    }

    @Bean
    public Step ticketmasterGroupRefreshWorkerStep() {
        return new StepBuilder("ticketmasterGroupRefreshWorkerStep", jobRepository)
                .<OverseaGroupRef, OverseaGroupRefreshItem>chunk(GROUP_CHUNK_SIZE, transactionManager)
                .reader(ticketmasterGroupReader(null, null))
                .processor(ticketmasterGroupRefreshProcessor(null))
                .writer(ticketmasterGroupRefreshWriter())
                .faultTolerant()
                .skipLimit(10)
                .skip(Exception.class)
                .listener(overseaGroupRefreshSkipListener)
                .build();
    }

    @Bean
    @StepScope
    public JdbcPagingItemReader<OverseaGroupRef> ticketmasterGroupReader(
            @Value("#{stepExecutionContext['minId']}") Long minId,
            @Value("#{stepExecutionContext['maxId']}") Long maxId) {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        factory.setSelectClause("SELECT id, group_key");
        factory.setFromClause("oversea_performance_group");
        factory.setWhereClause("id >= :minId AND id <= :maxId");
        factory.setSortKeys(Map.of("id", Order.ASCENDING));
        PagingQueryProvider queryProvider;
        try {
            queryProvider = factory.getObject();
        } catch (Exception e) {
            throw new IllegalStateException("[TicketmasterBatch] 묶음 Reader QueryProvider 생성 실패", e);
        }
        return new JdbcPagingItemReaderBuilder<OverseaGroupRef>()
                .name("ticketmasterGroupReader")
                .dataSource(dataSource)
                .queryProvider(queryProvider)
                .parameterValues(Map.of("minId", minId, "maxId", maxId))
                .pageSize(GROUP_CHUNK_SIZE)
                .rowMapper((rs, n) -> new OverseaGroupRef(rs.getLong("id"), rs.getString("group_key")))
                .saveState(false)
                .build();
    }

    // 대표 회차(오늘 이후 가장 가까운 회차)의 기준일. Job 시작 시각(schedulerRunAt)에서 정해 재시작해도 같은 날짜로
    // 계산한다(ticketmasterJobListener 참고).
    @Bean
    @StepScope
    public OverseaGroupRefreshProcessor ticketmasterGroupRefreshProcessor(
            @Value("#{jobExecutionContext['schedulerRunAt']}") LocalDateTime schedulerRunAt) {
        return new OverseaGroupRefreshProcessor(overseaPerformanceRepository, schedulerRunAt.toLocalDate());
    }

    @Bean
    public OverseaGroupRefreshWriter ticketmasterGroupRefreshWriter() {
        return new OverseaGroupRefreshWriter(overseaPerformanceGroupJdbcRepository);
    }

    // ────────────────────────── Step 5: 빈 묶음 정리 (Tasklet) ──────────────────────────

    // 묶음이 비었는지는 Step 4의 모든 파티션이 끝나야 알 수 있어 따로 둔다.
    @Bean
    public Step ticketmasterGroupCleanupStep() {
        return new StepBuilder("ticketmasterGroupCleanupStep", jobRepository)
                .tasklet(new OverseaGroupCleanupTasklet(overseaPerformanceGroupRepository, favoriteRepository),
                        transactionManager)
                .build();
    }
}
