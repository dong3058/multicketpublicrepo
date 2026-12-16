package com.yeogong.demo.kopisrest.batch;

import com.yeogong.demo.kopisrest.dto.IdRange;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.repository.KopisOrderQueryRepository;
import com.yeogong.demo.kopisrest.service.KopisSendService;
import com.yeogong.demo.kopisrest.service.KopisSummaryExtractionService;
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
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;

/**
 * 월단위(monthlysumList) 전송 배치.
 *
 * <pre>
 * kopisMonthlyJob
 *  ├─ monthlySumExtractManagerStep (4-way 파티션, performance_id 범위 — KopisDailyBatchConfig와 동일 패턴)
 *  │    └─ Worker × 4: KopisSummaryExtractionService.stageAggregates(전월 1일~말일)
 *  └─ monthlySumSendStep           (비파티션 Tasklet, sortKey 순 1000건씩 순차 POST)
 * </pre>
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class KopisMonthlyBatchConfig {

    private static final int GRID_SIZE = 4;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final KopisOrderQueryRepository kopisOrderQueryRepository;
    private final KopisSummaryExtractionService kopisSummaryExtractionService;
    private final KopisSendService kopisSendService;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;

    @Bean
    public Job kopisMonthlyJob() {
        return new JobBuilder("kopisMonthlyJob", jobRepository)
                .start(monthlySumExtractManagerStep())
                .next(monthlySumSendStep())
                .listener(kopisMonthlyJobListener())
                .build();
    }

    /** target_month(= 전월 1일)를 1회만 계산해 저장 — "전월 데이터는 이번달 1일 00시 진행" 규칙 그대로다. */
    @Bean
    public JobExecutionListener kopisMonthlyJobListener() {
        return new JobExecutionListener() {
            @Override
            public void beforeJob(JobExecution jobExecution) {
                ExecutionContext context = jobExecution.getExecutionContext();
                if (context.containsKey("targetMonth")) {
                    log.info("[KopisMonthlyBatch] Job 재시작 — 최초 실행의 targetMonth={} 유지", context.getString("targetMonth"));
                    return;
                }
                // targetMonth JobParameter(yyyy-MM-dd, 아무 날짜나)가 있으면 그 달로(특정 달 재전송용) — 없으면
                // 스케줄 규칙대로 전월.
                String requested = jobExecution.getJobParameters().getString("targetMonth");
                LocalDate targetMonth = (requested != null ? LocalDate.parse(requested) : LocalDate.now().minusMonths(1))
                        .withDayOfMonth(1);
                context.putString("targetMonth", targetMonth.toString());
                log.info("[KopisMonthlyBatch] Job 시작(최초) — targetMonth={}", targetMonth);
            }

            @Override
            public void afterJob(JobExecution jobExecution) {
                log.info("[KopisMonthlyBatch] Job 완료 — status={}", jobExecution.getStatus());
            }
        };
    }

    // ═══════════════════ 1. monthlySum 추출 (Manager/Worker 파티션) ═══════════════════

    @Bean
    public Step monthlySumExtractManagerStep() {
        return new StepBuilder("kopisMonthlySumExtractManagerStep", jobRepository)
                .partitioner("kopisMonthlySumExtractWorkerStep", monthlySumExtractPartitioner())
                .step(monthlySumExtractWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public KopisIdRangePartitioner monthlySumExtractPartitioner() {
        IdRange range = kopisOrderQueryRepository.getPerformanceIdRange();
        return new KopisIdRangePartitioner("kopisMonthlySumExtractPartition", range.getMinId(), range.getMaxId());
    }

    @Bean
    public Step monthlySumExtractWorkerStep() {
        return new StepBuilder("kopisMonthlySumExtractWorkerStep", jobRepository)
                .tasklet(monthlySumExtractTasklet(null, null, null), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public KopisSummaryExtractTasklet monthlySumExtractTasklet(
            @Value("#{stepExecutionContext['partitionMinId']}") Long partitionMinId,
            @Value("#{stepExecutionContext['partitionMaxId']}") Long partitionMaxId,
            @Value("#{jobExecutionContext['targetMonth']}") String targetMonthStr
    ) {
        LocalDate targetMonth = LocalDate.parse(targetMonthStr);
        return new KopisSummaryExtractTasklet(kopisSummaryExtractionService, KopisOutboundGubun.MONTHLY_SUM,
                targetMonth, targetMonth.atStartOfDay(), targetMonth.plusMonths(1).atStartOfDay(),
                partitionMinId, partitionMaxId);
    }

    // ═══════════════════ 2. monthlySum 전송 (비파티션, 순차) ═══════════════════

    @Bean
    public Step monthlySumSendStep() {
        return new StepBuilder("kopisMonthlySumSendStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    String targetMonthStr = (String) chunkContext.getStepContext()
                            .getJobExecutionContext().get("targetMonth");
                    // 청크 하나 = 트랜잭션 하나 — 남았으면 CONTINUABLE로 같은 Tasklet을 새 트랜잭션으로 다시 부른다
                    boolean remaining = kopisSendService.sendMonthlySumListChunk(LocalDate.parse(targetMonthStr));
                    return remaining ? RepeatStatus.CONTINUABLE : RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }
}
