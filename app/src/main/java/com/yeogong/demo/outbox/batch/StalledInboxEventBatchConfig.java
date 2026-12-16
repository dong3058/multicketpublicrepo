package com.yeogong.demo.outbox.batch;

import com.yeogong.demo.outbox.repository.InboxEventRepository;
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
import org.springframework.batch.item.database.Order;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 처리 도중 멈춘 inbox 이벤트를 FAILED로 바꾸는 배치(매일 03시, {@link StalledInboxEventScheduler}).
 *
 * <p>소비자가 처리 중에 죽거나 FAILED 기록마저 실패하면, 같은 메시지의 재전달은 처리권 때문에 건너뛰어져 MQ에서 사라지고 행만
 * RECEIVED로 남는다. 타입과 관계없이 처리권이 만료된 RECEIVED를 FAILED로 바꿔 관리자 목록(FAILED)에 올린다 — 재실행 허용
 * 타입은 관리자가 재실행하고, 나머지(알림·메일 등)는 확인 처리로 닫는다. 다시 실행하지는 않는다.</p>
 *
 * <pre>
 * stalledInboxEventJob
 *   stalledInboxEventJobListener — cutoff(배치 시작 시각, DB 시계) 저장, 재시작이면 최초 값 유지
 *   stalledInboxEventManagerStep
 *     └─ StalledInboxEventPartitioner: 대상 id MIN/MAX → 4등분
 *          │ 4개 파티션 병렬
 *        stalledInboxEventWorkerStep (파티션마다)
 *          reader: SELECT id FROM inbox_event
 *                  WHERE status = 'RECEIVED' AND (lease_until IS NULL OR lease_until &lt; :cutoff)
 *                    AND id BETWEEN :min AND :max  ORDER BY id  (100건씩, id 기준 keyset)
 *          writer: InboxEventRepository.failStalledReceived(ids)
 *                  — 지금도 RECEIVED이고 처리권이 만료된 행만 UPDATE(읽은 뒤 소비자가 다시 잡은 행은 건드리지 않음)
 * </pre>
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class StalledInboxEventBatchConfig {

    static final String FAILURE_REASON = "처리 도중 멈춤(처리권 만료) — 정리 배치가 FAILED로 전환";

    private static final int GRID_SIZE = 4;
    private static final int CHUNK_SIZE = 100;
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final InboxEventRepository inboxEventRepository;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;

    @Bean
    public Job stalledInboxEventJob() {
        return new JobBuilder("stalledInboxEventJob", jobRepository)
                .start(stalledInboxEventManagerStep())
                .listener(stalledInboxEventJobListener())
                .build();
    }

    /**
     * 배치 기준 시각(cutoff)을 JobExecutionContext에 저장한다. 재시작이면 최초 실행의 값을 그대로 쓴다 — 매번 다시 계산하면 같은
     * JobInstance를 재시작해도 최초 실행과 다른 기준으로 대상을 고르게 된다.
     */
    @Bean
    public JobExecutionListener stalledInboxEventJobListener() {
        return new JobExecutionListener() {
            @Override
            public void beforeJob(JobExecution jobExecution) {
                ExecutionContext context = jobExecution.getExecutionContext();
                if (context.containsKey("cutoff")) {
                    log.info("[StalledInboxBatch] Job 재시작 — 최초 실행의 cutoff={} 유지", context.getString("cutoff"));
                    return;
                }
                // 처리권이 DB now()로 정해지므로 기준 시각도 DB 시각으로 잡는다
                LocalDateTime cutoff = inboxEventRepository.currentDbTime();
                context.putString("cutoff", cutoff.format(FORMATTER));
                log.info("[StalledInboxBatch] Job 시작(최초) — cutoff={}", cutoff);
            }

            @Override
            public void afterJob(JobExecution jobExecution) {
                long written = jobExecution.getStepExecutions().stream().mapToLong(s -> s.getWriteCount()).sum();
                log.info("[StalledInboxBatch] Job 완료 — status={}, 읽은 건수(파티션 합)={}", jobExecution.getStatus(), written);
            }
        };
    }

    @Bean
    public Step stalledInboxEventManagerStep() {
        return new StepBuilder("stalledInboxEventManagerStep", jobRepository)
                .partitioner("stalledInboxEventWorkerStep", stalledInboxEventPartitioner(null))
                .step(stalledInboxEventWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public StalledInboxEventPartitioner stalledInboxEventPartitioner(
            @Value("#{jobExecutionContext['cutoff']}") String cutoff) {
        return new StalledInboxEventPartitioner(inboxEventRepository, GRID_SIZE, LocalDateTime.parse(cutoff, FORMATTER));
    }

    // 청크 하나가 UPDATE 한 번이다. 실패하면 Step이 실패하고, 남은 행은 다음 실행(또는 재시작)이 다시 고른다 — 이미 FAILED가 된
    // 행은 대상에서 빠지므로 다시 해도 결과가 같다.
    @Bean
    public Step stalledInboxEventWorkerStep() {
        return new StepBuilder("stalledInboxEventWorkerStep", jobRepository)
                .<Long, Long>chunk(CHUNK_SIZE, transactionManager)
                .reader(stalledInboxEventItemReader(null, null, null))
                .writer(chunk -> {
                    int changed = inboxEventRepository.failStalledReceived(new ArrayList<>(chunk.getItems()), FAILURE_REASON);
                    log.info("[StalledInboxBatch] 청크 처리 — 읽음 {}건, FAILED 전환 {}건", chunk.size(), changed);
                })
                .build();
    }

    // id 기준 keyset 페이지라, 앞 페이지 행이 FAILED로 바뀌어 조건에서 빠져도 다음 페이지가 밀리지 않는다.
    @Bean
    @StepScope
    public JdbcPagingItemReader<Long> stalledInboxEventItemReader(
            @Value("#{stepExecutionContext['partitionMinId']}") Long partitionMinId,
            @Value("#{stepExecutionContext['partitionMaxId']}") Long partitionMaxId,
            @Value("#{jobExecutionContext['cutoff']}") String cutoff) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("partitionMinId", partitionMinId);
        params.put("partitionMaxId", partitionMaxId);
        params.put("cutoff", Timestamp.valueOf(LocalDateTime.parse(cutoff, FORMATTER)));

        return new JdbcPagingItemReaderBuilder<Long>()
                .name("stalledInboxEventItemReader")
                .dataSource(dataSource)
                .queryProvider(stalledInboxEventQueryProvider())
                .parameterValues(params)
                .pageSize(CHUNK_SIZE)
                .rowMapper((rs, rowNum) -> rs.getLong("id"))
                .saveState(false)
                .build();
    }

    @Bean
    public PagingQueryProvider stalledInboxEventQueryProvider() {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        factory.setSelectClause("SELECT id");
        factory.setFromClause("FROM inbox_event");
        factory.setWhereClause("""
                status = 'RECEIVED'
                AND (lease_until IS NULL OR lease_until < :cutoff)
                AND id >= :partitionMinId
                AND id <= :partitionMaxId
                """);
        Map<String, Order> sortKeys = new LinkedHashMap<>();
        sortKeys.put("id", Order.ASCENDING);
        factory.setSortKeys(sortKeys);
        try {
            return factory.getObject();
        } catch (Exception e) {
            throw new IllegalStateException("[StalledInboxBatch] PagingQueryProvider 생성 실패", e);
        }
    }
}
