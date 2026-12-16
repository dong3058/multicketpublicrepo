package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import com.yeogong.demo.performance.port.AutoCompleteIndex;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.database.JdbcPagingItemReader;
import org.springframework.batch.item.database.Order;
import org.springframework.batch.item.database.PagingQueryProvider;
import org.springframework.batch.item.database.builder.JdbcPagingItemReaderBuilder;
import org.springframework.batch.item.database.support.SqlPagingQueryProviderFactoryBean;
import org.springframework.batch.item.support.ListItemReader;
import org.springframework.data.domain.PageRequest;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestTemplate;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 공연 묶음 백필 Job — 묶음 도입 전에 저장된 회차·즐겨찾기를 묶음 구조로 옮긴다. 대상을 id 순으로 차례대로 처리하면 되므로
 * 파티셔닝 없이 돈다. 앞의 네 단계는 DB만 쓰고 빨리 끝나며, API를 쓰는 마지막 단계만 오래 걸린다.
 *
 * <ol>
 *   <li>키 없는 회차에 묶음 키 채우기 ({@link OverseaGroupKeyFillTasklet})</li>
 *   <li>없는 묶음 만들기 + 묶음 없는 회차 연결</li>
 *   <li>카드 값이 없는 새 묶음의 카드 값 계산 (수집 Job과 같은 Processor/Writer)</li>
 *   <li>옛 즐겨찾기(ref_id = 회차 id)를 묶음 id로 변환. 이어서 상세를 아직 받지 않은 회차를 상세 API로 채우고(최대
 *       2,000건), 국가·시작일이 빈 묶음의 카드 값을 다시 계산한 뒤 자동완성 다시 적재</li>
 *   <li>EVENT 묶음 회차의 attraction/venue를 상세 API로 채우기 ({@link OverseaGroupKeyBackfillTasklet}) — 묶음 이동과
 *       그에 따른 즐겨찾기 이동은 다음 수집 Job의 묶음 재계산·정리 단계가 한다</li>
 * </ol>
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class OverseaGroupBackfillBatchConfig {

    // 상세 API를 부르는 5단계의 실행당 상한. 백필은 기동 때 한 번만 돌므로 기존 회차(약 1,400건)를 한 번에 끝내도록
    // 넉넉히 잡았다. dev·prod가 같은 키의 하루 5,000회를 나눠 쓰므로, 같은 날 수집 Job(최대 1,470회)까지 돌면 서버당
    // 3,000회 가까이 쓸 수 있다 — 한도에 걸리면 429로 멈추고 남은 회차는 다음 기동 때 이어간다.
    private static final int EVENT_KEY_MAX_CALLS_PER_RUN = 2000;
    private static final int CARD_CHUNK_SIZE = 100;
    private static final int DETAIL_CHUNK_SIZE = 20;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final OverseaPerformanceRepository overseaPerformanceRepository;
    private final OverseaPerformanceGroupJdbcRepository overseaPerformanceGroupJdbcRepository;
    private final OverseaGroupBackfillJdbcRepository overseaGroupBackfillJdbcRepository;
    private final AutoCompleteIndex autoCompleteIndex;
    private final TicketmasterApiRateLimiter ticketmasterApiRateLimiter;

    @Value("${discovery.apikey}")
    private String apiKey;

    @Value("${discovery.base-url}")
    private String baseUrl;

    @Bean
    public Job overseaGroupBackfillJob() {
        // 상세 채우기·빈 카드 계산은 즐겨찾기 변환 뒤에 둔다 — 그 앞의 DB 단계가 먼저 끝나야 기존 해외 공연이 목록·찜에
        // 빨리 돌아온다. 자동완성은 카드 값이 다 채워진 뒤 한 번만 적재한다.
        return new JobBuilder("overseaGroupBackfillJob", jobRepository)
                .start(overseaGroupBackfillKeyStep())
                .next(overseaGroupBackfillLinkStep())
                .next(overseaGroupBackfillCardStep())
                .next(overseaGroupBackfillFavoriteStep())
                .next(overseaGroupBackfillDetailStep())
                .next(overseaGroupBackfillEmptyCardStep())
                .next(overseaGroupBackfillAutoCompleteStep())
                .next(overseaGroupKeyBackfillStep())
                .build();
    }

    // ── 4-2. 상세를 아직 받지 않은 회차의 상세 채우기 ──

    // 수집 Job의 상세 단계와 같은 Processor로 날짜·공연장·도시·국가·가격·판매 기간을 채운다. 수집 Job은 실행당 1,200건만
    // 받으므로, 기동 때 밀린 회차를 한 번에 받는다. 호출은 공유 버킷(서버당 초당 2회)을 따르고, 실패한 회차는
    // detail_synced_at이 비어 있는 채로 남아 다음 수집이나 다음 기동 때 다시 시도된다.
    @Bean
    public Step overseaGroupBackfillDetailStep() {
        return new StepBuilder("overseaGroupBackfillDetailStep", jobRepository)
                .<Long, OverseaPerformance>chunk(DETAIL_CHUNK_SIZE, transactionManager)
                .reader(overseaGroupBackfillDetailReader())
                .processor(new TicketmasterDetailItemProcessor(restTemplate, objectMapper, baseUrl, apiKey,
                        overseaPerformanceRepository, ticketmasterApiRateLimiter))
                .writer(chunk -> overseaPerformanceRepository.saveAll(chunk.getItems()))
                .build();
    }

    @Bean
    @StepScope
    public ListItemReader<Long> overseaGroupBackfillDetailReader() {
        List<Long> ids = overseaPerformanceRepository.findIdsByDetailNotSynced(
                PageRequest.of(0, EVENT_KEY_MAX_CALLS_PER_RUN));
        log.info("[OverseaGroupBackfill] 상세 미수집 회차 {}건 채우기 시작", ids.size());
        return new ListItemReader<>(ids);
    }

    // ── 4-3. 카드 값이 빈 묶음 다시 계산 ──

    // 상세는 회차 테이블만 채우므로, 국가나 시작일이 빈 묶음의 카드 값을 1단계 결과로 다시 계산한다. 공연장이 없는 EVENT
    // 묶음처럼 상세로도 채워지지 않는 묶음은 매번 다시 계산되지만 DB만 써서 금방 끝난다.
    @Bean
    public Step overseaGroupBackfillEmptyCardStep() {
        return new StepBuilder("overseaGroupBackfillEmptyCardStep", jobRepository)
                .<OverseaGroupRef, OverseaGroupRefreshItem>chunk(CARD_CHUNK_SIZE, transactionManager)
                .reader(overseaGroupBackfillEmptyCardReader())
                .processor(overseaGroupBackfillCardProcessor())
                .writer(new OverseaGroupRefreshWriter(overseaPerformanceGroupJdbcRepository))
                .build();
    }

    @Bean
    @StepScope
    public JdbcPagingItemReader<OverseaGroupRef> overseaGroupBackfillEmptyCardReader() {
        return groupRefReader("overseaGroupBackfillEmptyCardReader", "country IS NULL OR start_date IS NULL");
    }

    // ── 1. 키 없는 회차에 묶음 키 채우기 ──

    @Bean
    public Step overseaGroupBackfillKeyStep() {
        return new StepBuilder("overseaGroupBackfillKeyStep", jobRepository)
                .tasklet(overseaGroupKeyFillTasklet(), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public OverseaGroupKeyFillTasklet overseaGroupKeyFillTasklet() {
        return new OverseaGroupKeyFillTasklet(overseaGroupBackfillJdbcRepository);
    }

    // ── 2. 없는 묶음 만들기 + 묶음 없는 회차 연결 ──

    @Bean
    public Step overseaGroupBackfillLinkStep() {
        return new StepBuilder("overseaGroupBackfillLinkStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    int created = overseaPerformanceGroupJdbcRepository.insertMissingGroups();
                    int linked = overseaGroupBackfillJdbcRepository.linkUnassignedEvents();
                    log.info("[OverseaGroupBackfill] 묶음 생성 {}개, 회차 연결 {}건", created, linked);
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ── 3. 카드 값이 없는 새 묶음의 카드 값 계산 ──

    // 묶음은 회차가 연결된 뒤 처음 계산되기 전까지 event_count가 0이다. 수집 Job의 묶음 재계산과 같은 Processor/Writer를
    // 쓰고, 파티션 없이 id 순으로 읽는다. 대표 회차의 기준일은 오늘이다(다음 수집 때 수집 Job 기준일로 다시 계산된다).
    @Bean
    public Step overseaGroupBackfillCardStep() {
        return new StepBuilder("overseaGroupBackfillCardStep", jobRepository)
                .<OverseaGroupRef, OverseaGroupRefreshItem>chunk(CARD_CHUNK_SIZE, transactionManager)
                .reader(overseaGroupBackfillCardReader())
                .processor(overseaGroupBackfillCardProcessor())
                .writer(new OverseaGroupRefreshWriter(overseaPerformanceGroupJdbcRepository))
                .build();
    }

    @Bean
    @StepScope
    public JdbcPagingItemReader<OverseaGroupRef> overseaGroupBackfillCardReader() {
        return groupRefReader("overseaGroupBackfillCardReader", "event_count = 0");
    }

    private JdbcPagingItemReader<OverseaGroupRef> groupRefReader(String name, String whereClause) {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        factory.setSelectClause("SELECT id, group_key");
        factory.setFromClause("oversea_performance_group");
        factory.setWhereClause(whereClause);
        factory.setSortKeys(Map.of("id", Order.ASCENDING));
        PagingQueryProvider queryProvider;
        try {
            queryProvider = factory.getObject();
        } catch (Exception e) {
            throw new IllegalStateException("[OverseaGroupBackfill] 묶음 Reader QueryProvider 생성 실패", e);
        }
        return new JdbcPagingItemReaderBuilder<OverseaGroupRef>()
                .name(name)
                .dataSource(dataSource)
                .queryProvider(queryProvider)
                .pageSize(CARD_CHUNK_SIZE)
                .rowMapper((rs, n) -> new OverseaGroupRef(rs.getLong("id"), rs.getString("group_key")))
                .saveState(false)
                .build();
    }

    @Bean
    @StepScope
    public OverseaGroupRefreshProcessor overseaGroupBackfillCardProcessor() {
        return new OverseaGroupRefreshProcessor(overseaPerformanceRepository, LocalDate.now());
    }

    // ── 4. 옛 즐겨찾기(회차 id) → 묶음 id ──

    @Bean
    public Step overseaGroupBackfillFavoriteStep() {
        return new StepBuilder("overseaGroupBackfillFavoriteStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    OverseaGroupBackfillJdbcRepository.FavoriteMigration result =
                            overseaGroupBackfillJdbcRepository.migrateLegacyFavorites();
                    log.info("[OverseaGroupBackfill] 즐겨찾기 변환 {}건, 중복 정리 {}건",
                            result.migrated(), result.deletedDuplicates());
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ── 4-1. 자동완성 다시 적재 ──

    // 자동완성은 기동 완료 시 한 번, 그 뒤로는 매일 자정에만 적재된다. 기동 직후 적재는 이 백필이 묶음을 만들기 전에
    // 끝나므로, 묶음을 만든 뒤 한 번 더 적재해야 기존 해외 공연이 다음 자정까지 자동완성에서 빠지지 않는다.
    @Bean
    public Step overseaGroupBackfillAutoCompleteStep() {
        return new StepBuilder("overseaGroupBackfillAutoCompleteStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    autoCompleteIndex.uploadAutoCompleteData();
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ── 5. EVENT 묶음 회차의 attraction/venue를 상세 API로 채우기 ──

    @Bean
    public Step overseaGroupKeyBackfillStep() {
        return new StepBuilder("overseaGroupKeyBackfillStep", jobRepository)
                .tasklet(overseaGroupKeyBackfillTasklet(), transactionManager)
                .build();
    }

    @Bean
    @StepScope
    public OverseaGroupKeyBackfillTasklet overseaGroupKeyBackfillTasklet() {
        return new OverseaGroupKeyBackfillTasklet(restTemplate, objectMapper, baseUrl, apiKey,
                overseaGroupBackfillJdbcRepository, ticketmasterApiRateLimiter, EVENT_KEY_MAX_CALLS_PER_RUN);
    }
}
