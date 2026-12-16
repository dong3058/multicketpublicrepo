package com.yeogong.demo.payment.batch;

import com.yeogong.demo.config.batch.JobExecutionScopedRetryKeyGenerator;
import com.yeogong.demo.payment.pending.PendingOrderCancellationService;
import com.yeogong.demo.payment.repository.OrderAdvanceRepository;
import com.yeogong.demo.ticket.exception.TicketException;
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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1시간마다 실행되는 PENDING 주문 만료 배치 설정 — Redis(Redisson) delayed queue(메인 경로,
 * {@code payment.pending.PendingOrderQueueProducer}/{@code PendingOrderQueueConsumer})가 놓친
 * 것만 뒤늦게 잡아내는 <b>안전망</b>이다. 메인 경로는 주문 생성 10분 후 즉시 처리하므로, 이 배치의
 * cutoff(1시간)까지 PENDING으로 남아있다는 것 자체가 이미 비정상 상황(Redis 데이터 유실, 컨슈머
 * 다운타임 등)임을 뜻한다.
 *
 * <h3>처리 흐름</h3>
 * <pre>
 * [Scheduler] ──1시간──▶ pendingOrderFailJob
 *                            │
 *                  pendingOrderJobListener (cutoff = now−1시간 저장)
 *                            │
 *                  pendingOrderManagerStep
 *                   └─ PendingOrderPartitioner
 *                        QueryDSL로 MIN/MAX orderId 조회 → 4등분
 *                            │ 4개 파티션 병렬
 *
 * <h3>메모리 효율</h3>
 * <ul>
 *   <li>Reader는 {@code id}(String) + {@code order_id}(Long) 두 컬럼만 읽는다.</li>
 *   <li>chunkSize = pag              ┌─────────────┼─────────────┐
 *  *      [Worker0]     [Worker1]     [Worker2]     [Worker3]
 *  *        JdbcPagingItemReader<String>
 *  *          SELECT id, order_id FROM orders
 *  *          WHERE  ticket_order_status = 'PENDING'
 *  *            AND  order_id BETWEEN :min AND :max
 *  *            AND  create_date < :cutoff
 *  *          ORDER BY order_id ASC          ← keyset pagination
 *  *          LIMIT 100
 *  *              │ (100건씩)
 *  *      PendingOrderItemProcessor
 *  *        └─ PendingOrderCancellationService.tryExpirePendingOrder(id)
 *  *             — 락 선점(tryLock) → PENDING 재확인 → FAIL + 재고 복원
 *  *              │
 *  *      no-op Writer  (모든 처리는 Processor 청크 TX에서 완료)
 *  * </pre>
 *  *eSize = 100 으로 한 번에 100건만 메모리에 적재한다.</li>
 *   <li>keyset pagination(order_id 기준)으로 PENDING→FAIL 전환 후에도 페이지 안정성 보장.</li>
 * </ul>
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class PendingOrderBatchConfig {

    private static final int GRID_SIZE = 4;
    private static final int CHUNK_SIZE = 100;
    private static final long CUTOFF_MINUTES = 60L;
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final OrderAdvanceRepository orderAdvanceRepository;
    private final PendingOrderCancellationService pendingOrderCancellationService;
    private final PendingOrderSkipListener   pendingOrderSkipListener;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;

    // ═══════════════════════════════ Job ════════════════════════════════

    @Bean
    public Job pendingOrderFailJob() {
        return new JobBuilder("pendingOrderFailJob", jobRepository)
                .start(pendingOrderManagerStep())
                .listener(pendingOrderJobListener())
                .build();
    }

    /**
     * Job 시작 전 배치 기준 시각(cutoff = now − 1시간)을 JobExecutionContext에 저장한다.
     * Partitioner와 Reader 양쪽에서 공유한다.
     *
     * <p>재시작(restart) 시에는 최초 실행에서 저장된 cutoff를 그대로 유지한다 — 매번 무조건
     * 재계산하면 같은 JobInstance를 재시작해도 최초 실행과 다른 시각 기준을 참조하게 된다.</p>
     */
    @Bean
    public JobExecutionListener pendingOrderJobListener() {
        return new JobExecutionListener() {
            @Override
            public void beforeJob(JobExecution jobExecution) {
                ExecutionContext context = jobExecution.getExecutionContext();
                if (context.containsKey("cutoff")) {
                    log.info("[PendingOrderBatch] Job 재시작 — 최초 실행의 cutoff={} 유지", context.getString("cutoff"));
                    return;
                }
                LocalDateTime cutoff = LocalDateTime.now().minusMinutes(CUTOFF_MINUTES);
                context.putString("cutoff", cutoff.format(FORMATTER));
                log.info("[PendingOrderBatch] Job 시작(최초) — cutoff={}", cutoff);
            }

            @Override
            public void afterJob(JobExecution jobExecution) {
                long skipped = jobExecution.getStepExecutions().stream()
                        .mapToLong(s -> s.getSkipCount() + s.getProcessSkipCount())
                        .sum();
                log.info("[PendingOrderBatch] Job 완료 — status={}, skippedTotal={}",
                        jobExecution.getStatus(), skipped);
            }
        };
    }

    // ═════════════════════ Manager Step (Partitioner) ═══════════════════

    @Bean
    public Step pendingOrderManagerStep() {
        return new StepBuilder("pendingOrderManagerStep", jobRepository)
                .partitioner("pendingOrderWorkerStep", pendingOrderPartitioner(null))
                .step(pendingOrderWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    /**
     * @JobScope: Job 실행마다 새 인스턴스, jobExecutionContext['cutoff'] 주입
     * JDBC 없이 QueryDSL(OrderAdvanceRepository)로 MIN/MAX orderId 조회
     */
    @Bean
    @JobScope
    public PendingOrderPartitioner pendingOrderPartitioner(
            @Value("#{jobExecutionContext['cutoff']}") String cutoff) {
        LocalDateTime cutoffDate = LocalDateTime.parse(cutoff, FORMATTER);
        return new PendingOrderPartitioner(orderAdvanceRepository, GRID_SIZE, cutoffDate);
    }

    // ════════════════════════ Worker Step ═══════════════════════════════

    /**
     * <ul>
     *   <li>skipLimit(10) — 파티션당 10건 이상 예외 시 Step 실패</li>
     *   <li>skip(Exception.class) — 개별 주문 처리 실패 시 해당 건만 스킵</li>
     * </ul>
     */
    @Bean
    public Step pendingOrderWorkerStep() {
        return new StepBuilder("pendingOrderWorkerStep", jobRepository)
                .<Long, Long>chunk(CHUNK_SIZE, transactionManager)
                .reader(pendingOrderItemReader(null, null, null))
                .processor(pendingOrderItemProcessor())
                .writer(chunk -> {
                    // 모든 DB 처리는 Processor 내 @Transactional에서 완료됨
                    // Writer는 청크 TX 커밋 트리거 역할만 수행
                    if (log.isDebugEnabled()) {
                        log.debug("[PendingOrderBatch] 청크 커밋 — count={}", chunk.size());
                    }
                })
                .faultTolerant()
                .skipLimit(10)
                .skip(TicketException.class)
                // RetryContextCache가 Step 빈(싱글톤)에 붙어 JVM 생애 내내 보존되는 문제 — 자세한
                // 설명은 JobExecutionScopedRetryKeyGenerator 참고.
                .keyGenerator(JobExecutionScopedRetryKeyGenerator::scopeToCurrentJobExecution)
                .listener(pendingOrderSkipListener)
                .build();
    }

    // ══════════════════════════ Reader ══════════════════════════════════

    /**
     * 파티션의 orderId 구간에 해당하는 PENDING 주문 String id만 읽는다.
     *
     * <p><b>SELECT id, order_id</b> — {@code order_id}는 keyset 추적용(rowMapper로는 반환 안 함).</p>
     *
     * <p><b>keyset pagination</b>: {@code ORDER BY order_id ASC} 기준으로 정렬하여
     * 처리 완료(FAIL 전환)된 주문이 이후 페이지에서 제외되어도
     * {@code WHERE order_id > :lastOrderId} 조건으로 나머지 주문을 놓치지 않는다.</p>
     *
     * <p>{@code saveState=false}: 파티션별 Reader가 서로 독립적으로 동작한다.</p>
     */
    @Bean
    @StepScope
    public JdbcPagingItemReader<Long> pendingOrderItemReader(
            @Value("#{stepExecutionContext['partitionMinId']}") Long partitionMinId,
            @Value("#{stepExecutionContext['partitionMaxId']}") Long partitionMaxId,
            @Value("#{jobExecutionContext['cutoff']}")          String cutoff
    ) {
        // 빈 구간(minId > maxId)이면 쿼리 결과가 항상 공집합
        LocalDateTime cutoffDate = LocalDateTime.parse(cutoff, FORMATTER);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("partitionMinId", partitionMinId);
        params.put("partitionMaxId", partitionMaxId);
        params.put("cutoff",         Timestamp.valueOf(cutoffDate));

        return new JdbcPagingItemReaderBuilder<Long>()
                .name("pendingOrderItemReader")
                .dataSource(dataSource)
                .queryProvider(pendingOrderQueryProvider())
                .parameterValues(params)
                .pageSize(CHUNK_SIZE)       // 한 번에 100건만 메모리에 적재
                .rowMapper((rs, rowNum) -> rs.getLong("order_id"))
                .saveState(false)           // 병렬 파티션 — 개별 상태 저장 불필요
                .build();
    }

    /**
     * PostgreSQL keyset 페이지네이션 쿼리 빌더 (order_id 기준).
     *
     * <p>생성 SQL 예시 (첫 페이지):
     * <pre>
     *   SELECT id, order_id
     *   FROM   orders
     *   WHERE  ticket_order_status = 'PENDING'
     *     AND  order_id >= :partitionMinId
     *     AND  order_id <= :partitionMaxId
     *     AND  create_date < :cutoff
     *   ORDER BY order_id ASC
     *   LIMIT 100
     * </pre>
     * 이후 페이지 (keyset 조건 자동 추가):
     * <pre>
     *     AND  order_id > :lastOrderId      ← Spring Batch 자동 추가
     * </pre>
     * </p>
     */
    @Bean
    public PagingQueryProvider pendingOrderQueryProvider() {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        factory.setSelectClause("SELECT order_id");
        factory.setFromClause("FROM orders");
        factory.setWhereClause("""
                ticket_order_status = 'PENDING'
                AND order_id >= :partitionMinId
                AND order_id <= :partitionMaxId
                AND create_date < :cutoff
                """);

        // keyset pagination 기준 칼럼 — orderId(Long) 순서로 정렬
        Map<String, org.springframework.batch.item.database.Order> sortKeys = new LinkedHashMap<>();
        sortKeys.put("order_id", org.springframework.batch.item.database.Order.ASCENDING);
        factory.setSortKeys(sortKeys);

        try {
            return factory.getObject();
        } catch (Exception e) {
            throw new RuntimeException("[PendingOrderBatch] PagingQueryProvider 생성 실패", e);
        }
    }

    // ══════════════════════ Processor ═══════════════════════════════════

    @Bean
    @StepScope
    public PendingOrderItemProcessor pendingOrderItemProcessor() {
        return new PendingOrderItemProcessor(pendingOrderCancellationService);
    }
}
