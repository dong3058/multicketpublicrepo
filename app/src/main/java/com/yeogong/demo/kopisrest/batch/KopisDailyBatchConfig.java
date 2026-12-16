package com.yeogong.demo.kopisrest.batch;

import com.yeogong.demo.config.batch.JobExecutionScopedRetryKeyGenerator;
import com.yeogong.demo.kopisrest.dto.IdRange;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.repository.KopisOrderQueryRepository;
import com.yeogong.demo.kopisrest.service.KopisSendService;
import com.yeogong.demo.kopisrest.service.KopisSummaryExtractionService;
import com.yeogong.demo.kopisrest.service.KopisTicketExtractionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.JobScope;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.database.JdbcPagingItemReader;
import org.springframework.batch.item.database.PagingQueryProvider;
import org.springframework.batch.item.database.builder.JdbcPagingItemReaderBuilder;
import org.springframework.batch.item.database.support.SqlPagingQueryProviderFactoryBean;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 하루단위(ticketList + dailysumList) 전송 배치.
 *
 * <pre>
 * kopisDailyJob
 *  ├─ ticketExtractManagerStep   (4-way 파티션, order_id 범위 — PendingOrderBatchConfig와 동일 패턴)
 *  │    └─ Worker × 4: 대상 Order 조회 → KopisTicketExtractionService.stage(orderId, targetDate)
 *  ├─ ticketListSendStep         (비파티션 Tasklet, sortKey=orderId 순 1000건씩 순차 POST)
 *  ├─ dailySumExtractManagerStep (4-way 파티션, performance_id 범위)
 *  │    └─ Worker × 4: KopisSummaryExtractionService.stageAggregates(...)
 *  └─ dailySumSendStep           (비파티션 Tasklet, 0건이면 더미 1건+totCnt=0로 전송)
 * </pre>
 *
 * <p>ticketList는 추출 대상이 주문 건수만큼 많아질 수 있어 4-way 파티션으로 병렬 추출하지만,
 * dailysumList는 공연·회차 단위 집계라 행 수 자체가 훨씬 적다 — 그래도 같은 파티션 패턴을 재사용해
 * performance_id 범위로 나눈다(쿼리 분산 자체의 이득은 적어도, 배치 구조를 통일해 유지보수 비용을
 * 줄이는 쪽을 택했다).</p>
 *
 * <p>fromCnt/toCnt 분할전송 순서를 KOPIS가 검증하므로(1011 "전문의 순서가 틀립니다"), 추출(병렬)과
 * 전송(순차 단일 스레드)을 반드시 별개 Step으로 분리해야 한다 — {@code KopisOutboundItem}이 그
 * 중간 스테이징 지점이자 재시작 시 복구 지점이다.</p>
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class KopisDailyBatchConfig {

    private static final int GRID_SIZE = 4;
    private static final int CHUNK_SIZE = 100;
    /** 최초 시도 포함 총 시도 횟수 — RabbitmqConfig.batchRetryOperationsInterceptor의 SimpleRetryPolicy(2)보다 1회 더 준다. */
    private static final int RETRY_LIMIT = 3;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final KopisOrderQueryRepository kopisOrderQueryRepository;
    private final KopisTicketExtractionService kopisTicketExtractionService;
    private final KopisSummaryExtractionService kopisSummaryExtractionService;
    private final KopisSendService kopisSendService;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;

    // ═══════════════════════════════ Job ════════════════════════════════

    @Bean
    public Job kopisDailyJob() {
        return new JobBuilder("kopisDailyJob", jobRepository)
                .start(ticketExtractManagerStep())
                .next(ticketListSendStep())
                .next(dailySumExtractManagerStep())
                .next(dailySumSendStep())
                .listener(kopisDailyJobListener())
                .build();
    }

    /**
     * target_date(= 어제)를 JobExecutionContext에 1회만 계산해 저장한다 — "해당일자 다음날 00시 진행"
     * 규칙 그대로다. 재시작 시에는 최초 실행의 target_date를 그대로 유지한다
     * ({@code PendingOrderBatchConfig}의 cutoff 가드와 동일한 사상).
     */
    @Bean
    public JobExecutionListener kopisDailyJobListener() {
        return new JobExecutionListener() {
            @Override
            public void beforeJob(JobExecution jobExecution) {
                ExecutionContext context = jobExecution.getExecutionContext();
                if (context.containsKey("targetDate")) {
                    log.info("[KopisDailyBatch] Job 재시작 — 최초 실행의 targetDate={} 유지", context.getString("targetDate"));
                    return;
                }
                // targetDate JobParameter가 있으면 그 날짜로(특정 날짜 재전송용) — 없으면 스케줄 규칙대로 어제.
                String requested = jobExecution.getJobParameters().getString("targetDate");
                LocalDate targetDate = requested != null ? LocalDate.parse(requested) : LocalDate.now().minusDays(1);
                context.putString("targetDate", targetDate.toString());
                log.info("[KopisDailyBatch] Job 시작(최초) — targetDate={}", targetDate);
            }

            @Override
            public void afterJob(JobExecution jobExecution) {
                log.info("[KopisDailyBatch] Job 완료 — status={}", jobExecution.getStatus());
            }
        };
    }

    // ═══════════════════ 1. ticketList 추출 (Manager/Worker 파티션) ═══════════════════

    @Bean
    public Step ticketExtractManagerStep() {
        return new StepBuilder("kopisTicketExtractManagerStep", jobRepository)
                .partitioner("kopisTicketExtractWorkerStep", ticketExtractPartitioner(null))
                .step(ticketExtractWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public KopisIdRangePartitioner ticketExtractPartitioner(
            @Value("#{jobExecutionContext['targetDate']}") String targetDateStr) {
        LocalDate targetDate = LocalDate.parse(targetDateStr);
        IdRange range = kopisOrderQueryRepository.getOrderIdRange(
                targetDate.atStartOfDay(), targetDate.plusDays(1).atStartOfDay());
        return new KopisIdRangePartitioner("kopisTicketExtractPartition", range.getMinId(), range.getMaxId());
    }

    @Bean
    public Step ticketExtractWorkerStep() {
        return new StepBuilder("kopisTicketExtractWorkerStep", jobRepository)
                .<Long, Long>chunk(CHUNK_SIZE, transactionManager)
                .reader(ticketExtractItemReader(null, null, null))
                .processor(ticketExtractItemProcessor(null))
                .writer(chunk -> {
                    // 모든 DB 처리는 Processor 내 @Transactional(KopisTicketExtractionService)에서 완료됨
                })
                // skip은 쓰지 않는다 — 주문 1건이라도 빠지면 ticketList 합계가 dailysum 집계와 어긋나
                // 그날 전송분 전체가 KOPIS 1021로 거절된다. 일시 장애는 retry로 흡수하고, 재시도가
                // 소진되면 Step을 실패시켜 재시작(NOT EXISTS 필터로 이미 스테이징된 주문은 건너뜀)으로
                // 복구한다.
                .faultTolerant()
                .retry(Exception.class)
                .retryLimit(RETRY_LIMIT)
                .backOffPolicy(retryBackOffPolicy())
                // RetryContextCache가 Step 빈(싱글톤)에 붙어 JVM 생애 내내 보존되는 문제 — 자세한
                // 설명은 JobExecutionScopedRetryKeyGenerator 참고.
                .keyGenerator(JobExecutionScopedRetryKeyGenerator::scopeToCurrentJobExecution)
                .build();
    }

    /** RabbitmqConfig.batchRetryOperationsInterceptor와 같은 지수 백오프(1초 시작, 3배씩). */
    private ExponentialBackOffPolicy retryBackOffPolicy() {
        ExponentialBackOffPolicy backOffPolicy = new ExponentialBackOffPolicy();
        backOffPolicy.setInitialInterval(1000);
        backOffPolicy.setMultiplier(3.0);
        return backOffPolicy;
    }

    @Bean
    @StepScope
    public JdbcPagingItemReader<Long> ticketExtractItemReader(
            @Value("#{stepExecutionContext['partitionMinId']}") Long partitionMinId,
            @Value("#{stepExecutionContext['partitionMaxId']}") Long partitionMaxId,
            @Value("#{jobExecutionContext['targetDate']}") String targetDateStr
    ) {
        LocalDate targetDate = LocalDate.parse(targetDateStr);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("partitionMinId", partitionMinId);
        params.put("partitionMaxId", partitionMaxId);
        params.put("from", Timestamp.valueOf(targetDate.atStartOfDay()));
        params.put("to", Timestamp.valueOf(targetDate.plusDays(1).atStartOfDay()));
        params.put("targetDate", java.sql.Date.valueOf(targetDate));

        return new JdbcPagingItemReaderBuilder<Long>()
                .name("kopisTicketExtractItemReader")
                .dataSource(dataSource)
                .queryProvider(ticketExtractQueryProvider())
                .parameterValues(params)
                .pageSize(CHUNK_SIZE)
                .rowMapper((rs, rowNum) -> rs.getLong("order_id"))
                .saveState(false)
                .build();
    }

    /**
     * ticket_order_status는 보지 않는다 — paid_at/cancel_at이 대상 구간에 속하는지가 전부다
     * (주문이 나중에 취소돼 현재 상태가 바뀌어도 "그날 결제됐다"는 사실은 바뀌지 않는다).
     * {@link KopisOrderQueryRepository#getOrderIdRange}와 동일한 조건의 JDBC 버전이다.
     *
     * <p>공연 조건({@code EXISTS})은 dailysum 집계({@code getAggregates})와 같아야 1021에 안 걸린다 —
     * 창작자가 KOPIS 전송을 켠 공연만, KOPIS에서 받아온 공연(kopis_id 있음)은 제외한다. 금액 조건은
     * 없어 0원(무료/100% 할인) 주문도 포함된다.</p>
     *
     * <p>{@code NOT EXISTS} 절은 재시작 시 복구의 핵심이다 — {@code ticketExtractWorkerStep}은
     * 청크(100건)마다 별도 트랜잭션으로 커밋되므로, 파티션 중간에 죽은 뒤 재시작하면(Reader가
     * {@code saveState(false)}라 그 파티션을 처음부터 다시 읽는다) 이미 커밋된 주문까지 또 뽑혀
     * {@code KopisOutboundItem}에 중복 INSERT될 수 있었다(TODO.md 참고). 이미 이 gubun/targetDate로
     * 한 행이라도 스테이징된 주문은 애초에 다시 뽑지 않도록 걸러, 재처리 자체가 일어나지 않게 한다 —
     * {@code (gubun, target_date, ticket_innb, event_type)} 유니크 제약(changelog 103)은 이 필터를
     * 우회하는 예기치 못한 경로에 대한 2차 방어선이다.</p>
     *
     * <p>스테이징 여부는 {@code sort_key}가 아니라 그 주문의 첫 티켓 번호({@code orderId-1})로 확인한다 —
     * 한 주문의 티켓 행은 {@code KopisTicketExtractionService.stage} 트랜잭션 하나에서 순번 1부터 한꺼번에
     * 저장되므로 첫 행이 있으면 스테이징된 주문이다. 이렇게 해야 위 유니크 제약의 앞 세 컬럼
     * {@code (gubun, target_date, ticket_innb)}을 그대로 타 주문당 인덱스 조회 한 번으로 끝난다
     * ({@code sort_key}로 찾으면 맞는 인덱스가 없어 주문마다 그날 스테이징된 행 전체를 훑었다).</p>
     */
    @Bean
    public PagingQueryProvider ticketExtractQueryProvider() {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        factory.setSelectClause("SELECT order_id");
        factory.setFromClause("FROM orders");
        factory.setWhereClause("""
                order_id >= :partitionMinId
                AND order_id <= :partitionMaxId
                AND (
                    (paid_at >= :from AND paid_at < :to)
                    OR (cancel_at >= :from AND cancel_at < :to)
                )
                AND EXISTS (
                    SELECT 1 FROM performance p
                    WHERE p.id = orders.performance_id
                      AND p.kopis_send_enabled = TRUE
                      AND p.kopis_id IS NULL
                )
                AND NOT EXISTS (
                    SELECT 1 FROM kopis_outbound_item koi
                    WHERE koi.gubun = 'TICKET_LIST'
                      AND koi.target_date = :targetDate
                      AND koi.ticket_innb = orders.order_id || '-1'
                )
                """);

        Map<String, org.springframework.batch.item.database.Order> sortKeys = new LinkedHashMap<>();
        sortKeys.put("order_id", org.springframework.batch.item.database.Order.ASCENDING);
        factory.setSortKeys(sortKeys);

        try {
            return factory.getObject();
        } catch (Exception e) {
            throw new RuntimeException("[KopisDailyBatch] PagingQueryProvider 생성 실패", e);
        }
    }

    @Bean
    @StepScope
    public KopisTicketExtractItemProcessor ticketExtractItemProcessor(
            @Value("#{jobExecutionContext['targetDate']}") String targetDateStr) {
        return new KopisTicketExtractItemProcessor(kopisTicketExtractionService, LocalDate.parse(targetDateStr));
    }

    // ═══════════════════ 2. ticketList 전송 (비파티션, 순차) ═══════════════════

    @Bean
    public Step ticketListSendStep() {
        return new StepBuilder("kopisTicketListSendStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    String targetDateStr = (String) chunkContext.getStepContext()
                            .getJobExecutionContext().get("targetDate");
                    // 청크 하나 = 트랜잭션 하나 — 남았으면 CONTINUABLE로 같은 Tasklet을 새 트랜잭션으로 다시 부른다
                    boolean remaining = kopisSendService.sendTicketListChunk(LocalDate.parse(targetDateStr));
                    return remaining ? RepeatStatus.CONTINUABLE : RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ═══════════════════ 3. dailySum 추출 (Manager/Worker 파티션, performance_id 기준) ═══════════════════

    @Bean
    public Step dailySumExtractManagerStep() {
        return new StepBuilder("kopisDailySumExtractManagerStep", jobRepository)
                .partitioner("kopisDailySumExtractWorkerStep", dailySumExtractPartitioner())
                .step(dailySumExtractWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public KopisIdRangePartitioner dailySumExtractPartitioner() {
        IdRange range = kopisOrderQueryRepository.getPerformanceIdRange();
        return new KopisIdRangePartitioner("kopisDailySumExtractPartition", range.getMinId(), range.getMaxId());
    }

    @Bean
    public Step dailySumExtractWorkerStep() {
        return new StepBuilder("kopisDailySumExtractWorkerStep", jobRepository)
                .tasklet(dailySumExtractTasklet(null, null, null), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public KopisSummaryExtractTasklet dailySumExtractTasklet(
            @Value("#{stepExecutionContext['partitionMinId']}") Long partitionMinId,
            @Value("#{stepExecutionContext['partitionMaxId']}") Long partitionMaxId,
            @Value("#{jobExecutionContext['targetDate']}") String targetDateStr
    ) {
        LocalDate targetDate = LocalDate.parse(targetDateStr);
        return new KopisSummaryExtractTasklet(kopisSummaryExtractionService, KopisOutboundGubun.DAILY_SUM,
                targetDate, targetDate.atStartOfDay(), targetDate.plusDays(1).atStartOfDay(),
                partitionMinId, partitionMaxId);
    }

    // ═══════════════════ 4. dailySum 전송 (비파티션, 순차) ═══════════════════

    @Bean
    public Step dailySumSendStep() {
        return new StepBuilder("kopisDailySumSendStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    String targetDateStr = (String) chunkContext.getStepContext()
                            .getJobExecutionContext().get("targetDate");
                    // 청크 하나 = 트랜잭션 하나 — 남았으면 CONTINUABLE로 같은 Tasklet을 새 트랜잭션으로 다시 부른다
                    boolean remaining = kopisSendService.sendDailySumListChunk(LocalDate.parse(targetDateStr));
                    return remaining ? RepeatStatus.CONTINUABLE : RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }
}
