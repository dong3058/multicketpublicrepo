package com.yeogong.demo.settlement.batch;

import com.yeogong.demo.config.batch.JobExecutionScopedRetryKeyGenerator;
import com.yeogong.demo.config.batch.MinMaxIdPartitioner;
import com.yeogong.demo.settlement.service.SettlementCreationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.JobScope;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 정산 자동 생성 배치 — 매일 자정({@link SettlementScheduler}) 실행, 정산할 회차(ticket_date)의 id 범위를 4개
 * 파티션으로 나눠 병렬 처리한다.
 *
 * <pre>
 * settlementManagerStep — 회차 일시가 지났고 아직 정산 전(settled_at 없음)인 회차를 정산 생성
 * </pre>
 *
 * <p>시즌이 끝나기를 기다리지 않고 회차 단위로 정산한다 — 시즌 구조에서는 일반 공연·오픈런 구분이 없어, 시즌이 길면
 * 이미 끝난 회차의 정산이 시즌 끝까지 밀린다. 그래서 배치가 돌 때마다 진행 중인 시즌이든 끝난 시즌이든 지난 회차를
 * 정산으로 올린다. 시즌 상태로 거르지 않는 이유: 시즌 마지막 회차와 배치 사이에 시즌이 끝나 버리면 "진행 중 시즌"만
 * 보는 조건으로는 그 회차를 영영 고르지 못한다.</p>
 *
 * <p>대상은 주문을 훑지 않고 회차 테이블만으로 고른다 — 지났고, 정산 전이며, KOPIS 연동 공연이 아닌 회차(공연·회차
 * 삭제 여부와 무관). 정산을 마친 회차는 settled_at이 채워져 다시 대상이 되지 않는다. 판매가 없는 회차도 정산 완료로
 * 표시만 하고 넘어간다.</p>
 *
 * <p>Worker Step 처리 단위(청크 {@value #CHUNK_SIZE}개 회차):
 * <pre>
 * Reader    — 파티션 구간 내 정산 대상 회차 id를 50개씩 페이징 조회
 * Writer    — 청크의 회차를 {@link SettlementCreationService#settleRounds}로 한 번에 집계·벌크 INSERT 후 정산 완료로 표시 —
 *             PG 지급요청은 이 배치가 트리거하지 않는다(관리자 수동 트리거만 존재,
 *             {@code SettlementAdminService.requestPgTransfer})
 * </pre>
 *
 * <p>기준 시각은 Step/Reader/Processor/Writer 어디서도 {@code LocalDate/LocalDateTime.now()}를 직접
 * 호출하지 않고 job parameter {@value #JOB_PARAM_REFERENCE_DATE_TIME}로 전달받는다. 스케줄러는 매
 * 실행마다 현재 시각을 파라미터로 넣어 넘기지만, 재실행 시에는 동일한 기준 시각을 고정 파라미터로 넘겨
 * (runId만 새로 부여) 최초 실행과 동일한 판단 결과(정산 대상)를 재현할 수 있다.</p>
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class SettlementBatchConfig {

    public static final String JOB_PARAM_REFERENCE_DATE_TIME = "referenceDateTime";

    private static final int GRID_SIZE = 4;
    private static final int CHUNK_SIZE = 50;

    // 정산할 회차의 조건 — 지났고(enable_date 경과), 아직 정산 전이며, KOPIS 연동 공연이 아니다. 공연·회차 삭제 여부는 보지
    // 않는다 — 삭제(창작자 삭제·회원 탈퇴)된 공연이라도 이미 팔린 회차의 정산금은 창작자에게 지급해야 한다.
    // ticket_date를 별칭 없이 쓰는 이유: JdbcPagingItemReader의 정렬 키(id)가 별칭 없는 컬럼명이어야 페이징
    // 쿼리가 올바르게 생성된다.
    private static final String ROUND_CONDITION = """
            ticket_date.settled_at IS NULL
            AND ticket_date.enable_date <= %s
            AND EXISTS (
                SELECT 1 FROM performance_season s JOIN performance p ON p.id = s.performance_id
                WHERE s.id = ticket_date.season_id AND p.kopis_id IS NULL
            )
            """;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final SettlementCreationService settlementCreationService;
    private final SettlementSkipListener settlementSkipListener;

    @Qualifier("batchPartitionThread")
    private final TaskExecutor batchPartitionThread;

    // ═══════════════════════════════ Job ════════════════════════════════

    @Bean
    public Job settlementGenerationJob() {
        return new JobBuilder("settlementGenerationJob", jobRepository)
                .start(settlementManagerStep())
                .build();
    }

    // ═══════════════════════ Step: 지난 회차 정산 ═══════════════════════

    @Bean
    public Step settlementManagerStep() {
        return new StepBuilder("settlementManagerStep", jobRepository)
                .partitioner("settlementWorkerStep", settlementPartitioner(null))
                .step(settlementWorkerStep())
                .gridSize(GRID_SIZE)
                .taskExecutor(batchPartitionThread)
                .build();
    }

    @Bean
    @JobScope
    public Partitioner settlementPartitioner(
            @Value("#{jobParameters['referenceDateTime']}") String referenceDateTime) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.parse(referenceDateTime));
        return new MinMaxIdPartitioner(
                new JdbcTemplate(dataSource), GRID_SIZE,
                "SELECT MIN(ticket_date.id), MAX(ticket_date.id) FROM ticket_date WHERE "
                        + ROUND_CONDITION.formatted("?"),
                new Object[]{now},
                "settlementPartition"
        );
    }

    @Bean
    public Step settlementWorkerStep() {
        return new StepBuilder("settlementWorkerStep", jobRepository)
                .<Long, Long>chunk(CHUNK_SIZE, transactionManager)
                .reader(settlementReader(null, null, null))
                .writer(settlementWriter(null))
                .faultTolerant()
                .skipLimit(10)
                .skip(Exception.class)
                // RetryContextCache가 Step 빈(싱글톤)에 붙어 JVM 생애 내내 보존되는 문제 — 자세한
                // 설명은 JobExecutionScopedRetryKeyGenerator 참고.
                .keyGenerator(JobExecutionScopedRetryKeyGenerator::scopeToCurrentJobExecution)
                .listener(settlementSkipListener)
                .build();
    }

    @Bean
    @StepScope
    public JdbcPagingItemReader<Long> settlementReader(
            @Value("#{stepExecutionContext['minId']}") Long minId,
            @Value("#{stepExecutionContext['maxId']}") Long maxId,
            @Value("#{jobParameters['referenceDateTime']}") String referenceDateTime) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("minId", minId);
        params.put("maxId", maxId);
        params.put("now", Timestamp.valueOf(LocalDateTime.parse(referenceDateTime)));

        return new JdbcPagingItemReaderBuilder<Long>()
                .name("settlementReader")
                .dataSource(dataSource)
                .queryProvider(buildQueryProvider(
                        "SELECT id", "ticket_date",
                        "id >= :minId AND id <= :maxId AND " + ROUND_CONDITION.formatted(":now"),
                        "id"))
                .parameterValues(params)
                .pageSize(CHUNK_SIZE)
                .rowMapper((rs, n) -> rs.getLong("id"))
                .saveState(false)
                .build();
    }

    @Bean
    @StepScope
    public SettlementChunkWriter settlementWriter(
            @Value("#{jobParameters['referenceDateTime']}") String referenceDateTime) {
        return new SettlementChunkWriter(settlementCreationService, LocalDateTime.parse(referenceDateTime));
    }

    // ══════════════════════════ 공통 ════════════════════════════════════

    private PagingQueryProvider buildQueryProvider(String select, String from, String where, String sortCol) {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        factory.setSelectClause(select);
        factory.setFromClause(from);
        factory.setWhereClause(where);
        Map<String, Order> sortKeys = new LinkedHashMap<>();
        sortKeys.put(sortCol, Order.ASCENDING);
        factory.setSortKeys(sortKeys);
        try {
            return factory.getObject();
        } catch (Exception e) {
            throw new IllegalStateException("[SettlementBatch] QueryProvider 생성 실패: " + from, e);
        }
    }
}
