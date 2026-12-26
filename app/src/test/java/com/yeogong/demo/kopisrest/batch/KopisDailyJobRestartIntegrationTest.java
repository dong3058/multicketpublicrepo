package com.yeogong.demo.kopisrest.batch;

import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.jdbc.Sql;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.kopisrest.client.KopisrestApiException;
import com.yeogong.demo.kopisrest.client.KopisrestClient;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItemStatus;
import com.yeogong.demo.kopisrest.entity.KopisTransmissionLog;
import com.yeogong.demo.kopisrest.entity.KopisTransmissionStatus;
import com.yeogong.demo.kopisrest.mapper.KopisTicketItemMapper;
import com.yeogong.demo.kopisrest.port.KopisPort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.kopisrest.repository.KopisOutboundItemRepository;
import com.yeogong.demo.kopisrest.repository.KopisTransmissionLogRepository;
import com.yeogong.demo.kopisrest.service.KopisTicketExtractionService;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.ticket.repository.TicketPurChaseLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@code kopisDailyJob}을 실제 Postgres + 실제 Redis/RabbitMQ 위에서 {@link JobLauncher}로 직접
 * 실행해, 두 가지 실패 시나리오에서 DB 정합성과 재시작 지점을 검증한다.
 *
 * <p>accessKey가 아직 발급 전이라 실제 KOPIS 서버로는 쏠 수 없으므로 {@link KopisrestClient}를
 * mock으로 대체한다 — "배치 흐름/트랜잭션/재시작 경계"가 검증 대상이고, 실제 HTTP 응답 바디는 이번
 * 범위 밖이다. {@link KopisTicketExtractionService}도 특정 orderId에서만 실패를 주입할 수 있도록
 * spy로 감싼다(그 외 호출은 전부 실제 로직으로 위임).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
// 재시작 검증이 Spring Batch 메타 테이블(batch_job_instance 등)을 쓰는데, test 프로파일은 스키마를 Hibernate로만 만들어
// 배치 테이블이 없다. BatchTotalConfig의 @EnableBatchProcessing이 Boot 배치 자동 설정을 꺼서
// spring.batch.jdbc.initialize-schema도 먹지 않으므로, Spring Batch 기본 스키마 스크립트를 클래스 시작 전에 직접 실행한다
// (테이블 이름 batch_*가 tablePrefix와 같다). 이미 있으면(로컬 DB 재실행) CREATE 오류를 무시한다.
@Sql(scripts = "classpath:org/springframework/batch/core/schema-postgresql.sql",
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS,
        config = @SqlConfig(errorMode = SqlConfig.ErrorMode.CONTINUE_ON_ERROR))
@Import(KopisDailyJobRestartIntegrationTest.TestSupportConfig.class)
class KopisDailyJobRestartIntegrationTest {

    // 전체 컨텍스트 기동 시 AutoCompleteRedisService#uploadAutoCompleteData가 즉시 조회하는 리포지토리 —
    // BatchJobAdminServiceIntegrationTest와 동일한 이유로 mock 처리한다(배치 검증과 무관한 기존 이슈).
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private JobLauncher jobLauncher;
    @Autowired @Qualifier("kopisDailyJob") private Job kopisDailyJob;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Autowired private MemberRepository memberRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private PerformanceSeasonRepository seasonRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private TicketPurChaseLogRepository ticketPurChaseLogRepository;
    @Autowired private KopisOutboundItemRepository kopisOutboundItemRepository;
    @Autowired private KopisTransmissionLogRepository kopisTransmissionLogRepository;

    @Autowired private KopisTicketExtractionService kopisTicketExtractionServiceSpy;
    @Autowired private KopisrestClient kopisrestClientMock;
    @Autowired private TestSupportConfig.FailureSwitch failureSwitch;

    private static final long UNIT_PRICE = 10_000L;
    private LocalDate targetDate;

    /**
     * {@code kopisDailyJobListener}가 targetDate를 항상 {@code LocalDate.now().minusDays(1)}로
     * 계산하므로(JobParameters로 주입받지 않음) 테스트도 그 값을 그대로 따라간다. 매 테스트마다
     * 도메인 테이블을 통째로 비워 order_id 시퀀스를 1부터 다시 시작시킨다 — 두 테스트가 같은
     * targetDate를 공유해도 서로의 주문이 섞이지 않게 하기 위함이다.
     */
    @BeforeEach
    void setUp() {
        targetDate = LocalDate.now().minusDays(1);
        jdbcTemplate.execute("""
                TRUNCATE TABLE kopis_outbound_item, kopis_transmission_log, ticket_pur_chase_log,
                                orders, ticket_date, performance, member
                RESTART IDENTITY CASCADE
                """);
        Mockito.reset(kopisTicketExtractionServiceSpy, kopisrestClientMock);
        failureSwitch.failingOrderId = null;
        failureSwitch.transientFailingOrderId = null;
        failureSwitch.transientFailuresLeft.set(0);
    }

    @Test
    @DisplayName("추출 중 일시 실패(Exception)는 retry로 흡수돼 재시작 없이 한 번의 실행으로 전 주문이 스테이징·전송된다")
    void transientExtractionFailure_isRetried_andCompletesInSingleRun() throws Exception {
        Performance performance = createPerformance();
        TicketDate ticketDate = createTicketDate(performance);
        Member member = createMember();

        List<Long> orderIds = List.of(
                createPaidOrder(member, performance, ticketDate).getOrderId(),
                createPaidOrder(member, performance, ticketDate).getOrderId());

        failureSwitch.transientFailingOrderId = orderIds.get(0);
        failureSwitch.transientFailuresLeft.set(2); // retryLimit(3) 안에서 두 번 실패 후 성공

        JobExecution execution = jobLauncher.run(kopisDailyJob, fixedParams("transientFailure"));

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(stagedSortKeys(KopisOutboundItemStatus.SENT))
                .as("skip 없이 retry로 복구돼 두 주문 모두 중복 없이 SENT여야 한다")
                .containsExactlyInAnyOrderElementsOf(orderIds);
    }

    @Test
    @DisplayName("추출 재시도가 소진되면 주문을 건너뛰지 않고 Step을 실패시킨다(skip 없음)")
    void exhaustedRetry_failsStepInsteadOfSkipping() throws Exception {
        Performance performance = createPerformance();
        TicketDate ticketDate = createTicketDate(performance);
        Member member = createMember();
        Long orderId = createPaidOrder(member, performance, ticketDate).getOrderId();

        failureSwitch.transientFailingOrderId = orderId;
        failureSwitch.transientFailuresLeft.set(Integer.MAX_VALUE); // 계속 실패

        JobExecution execution = jobLauncher.run(kopisDailyJob, fixedParams("exhaustedRetry"));

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(stepStatus(execution, "kopisTicketExtractManagerStep")).isEqualTo(BatchStatus.FAILED);
        verify(kopisrestClientMock, never()).sendTicketList(any());
    }

    @Test
    @DisplayName("추출 파티션 중 하나가 하드 실패해도 이미 커밋된 다른 파티션 데이터는 보존되고, 재시작은 실패한 파티션만 다시 시도한다")
    void partitionHardFailure_preservesOtherPartitions_andRestartRetriesOnlyFailedPartition() throws Exception {
        Performance performance = createPerformance();
        TicketDate ticketDate = createTicketDate(performance);
        Member member = createMember();

        List<Long> orderIds = List.of(
                createPaidOrder(member, performance, ticketDate).getOrderId(),
                createPaidOrder(member, performance, ticketDate).getOrderId(),
                createPaidOrder(member, performance, ticketDate).getOrderId(),
                createPaidOrder(member, performance, ticketDate).getOrderId());
        long failingOrderId = orderIds.get(1); // gridSize=4, 주문 4건 → 파티션당 1건씩, 두 번째 파티션을 실패시킨다

        failureSwitch.failingOrderId = failingOrderId;

        JobParameters params = fixedParams("readerLevelFailure");

        JobExecution first = jobLauncher.run(kopisDailyJob, params);

        assertThat(first.getStatus()).isEqualTo(BatchStatus.FAILED);
        List<Long> stagedAfterFirstRun = stagedSortKeys(KopisOutboundItemStatus.PENDING);
        assertThat(stagedAfterFirstRun)
                .as("실패한 파티션의 chunk 트랜잭션은 롤백되어 해당 주문은 전혀 스테이징되지 않아야 한다")
                .doesNotContain(failingOrderId);
        assertThat(stagedAfterFirstRun)
                .as("실패와 무관한 다른 3개 파티션은 독립적으로 커밋돼 그대로 남아있어야 한다")
                .containsExactlyInAnyOrderElementsOf(orderIds.stream().filter(id -> id != failingOrderId).toList());

        List<Number> workerStepExecutionIdsBeforeRestart = partition1StepExecutionIds();

        failureSwitch.failingOrderId = null; // 원인(데이터) 제거

        JobExecution restarted = jobLauncher.run(kopisDailyJob, params);

        // ticketExtractWorkerStep에 keyGenerator(orderId + jobExecutionId)를 걸어둔 덕분에,
        // FaultTolerantChunkProcessor의 RetryContextCache가 이전 JobExecution의 소진 상태를
        // 재사용하지 않는다 — 원인을 고쳤으면 재시작이 실제로 다시 처리해 성공해야 한다
        // (이 keyGenerator가 없으면 재시작도 캐시된 예외를 그대로 재throw해 FAILED로 끝난다
        // — 직접 재현 확인함).
        assertThat(restarted.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        List<Number> workerStepExecutionIdsAfterRestart = partition1StepExecutionIds();
        assertThat(workerStepExecutionIdsAfterRestart)
                .as("재시작은 성공했던 파티션(0,2,3)의 StepExecution을 새로 만들지 않고, "
                        + "실패했던 파티션1만 새 StepExecution으로 다시 시도한다")
                .hasSize(workerStepExecutionIdsBeforeRestart.size() + 1);

        assertThat(partitionStepExecutionCount(first, restarted, "kopisTicketExtractPartition0")).isEqualTo(1);
        assertThat(partitionStepExecutionCount(first, restarted, "kopisTicketExtractPartition2")).isEqualTo(1);
        assertThat(partitionStepExecutionCount(first, restarted, "kopisTicketExtractPartition3")).isEqualTo(1);

        assertThat(stagedSortKeys(KopisOutboundItemStatus.SENT))
                .as("재시작 후에는 4건 모두 중복 없이 SENT로 완결되어야 한다")
                .containsExactlyInAnyOrderElementsOf(orderIds);
    }

    private List<Number> partition1StepExecutionIds() {
        return jdbcTemplate.queryForList(
                "SELECT step_execution_id FROM batch_step_execution " +
                        "WHERE step_name = 'kopisTicketExtractWorkerStep:kopisTicketExtractPartition1'",
                Number.class);
    }

    /** 이 테스트의 두 JobExecution(최초+재시작)에만 한정해서 센다 — batch_step_execution은 과거 실행 이력이 그대로 쌓여있다. */
    private long partitionStepExecutionCount(JobExecution first, JobExecution restarted, String partitionName) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM batch_step_execution WHERE step_name = ? AND job_execution_id IN (?, ?)",
                Long.class, "kopisTicketExtractWorkerStep:" + partitionName, first.getId(), restarted.getId());
    }

    @Test
    @DisplayName("ticketListSendStep(Tasklet)에서 전송이 실패하면 아이템은 SENT로 바뀌지 않고, 재시작은 이미 완료된 추출 Step을 다시 돌리지 않는다")
    void taskletSendFailure_doesNotMarkItemsSent_andRestartSkipsCompletedExtractionStep() throws Exception {
        Performance performance = createPerformance();
        TicketDate ticketDate = createTicketDate(performance);
        Member member = createMember();
        Long orderId = createPaidOrder(member, performance, ticketDate).getOrderId();

        AtomicBoolean shouldFailSend = new AtomicBoolean(true);
        doAnswer(invocation -> {
            if (shouldFailSend.get()) {
                throw new KopisrestApiException("의도적 전송 실패(테스트)");
            }
            return null;
        }).when(kopisrestClientMock).sendTicketList(any());

        JobParameters params = fixedParams("taskletLevelFailure");

        JobExecution first = jobLauncher.run(kopisDailyJob, params);

        assertThat(first.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(stepStatus(first, "kopisTicketExtractManagerStep")).isEqualTo(BatchStatus.COMPLETED);
        assertThat(stepStatus(first, "kopisTicketListSendStep")).isEqualTo(BatchStatus.FAILED);

        assertThat(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, targetDate, KopisOutboundItemStatus.PENDING))
                .as("전송 실패 — 아이템은 PENDING에 머물러야 한다(성공 기록은 롤백된 청크 트랜잭션에 있었다)")
                .isEqualTo(1);
        assertThat(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, targetDate, KopisOutboundItemStatus.SENT))
                .isEqualTo(0);
        assertThat(ticketListLogsByStatus(KopisTransmissionStatus.FAIL))
                .as("recordFailure는 REQUIRES_NEW라 청크 트랜잭션 롤백과 무관하게 독립 커밋되어 남아있어야 한다")
                .hasSize(1);

        shouldFailSend.set(false); // 원인 제거(모킹 자체는 유지, 더 이상 던지지 않음)
        Mockito.clearInvocations(kopisTicketExtractionServiceSpy); // 1차 실행에서의 정상 호출 1건을 검증 기준에서 제외

        JobExecution restarted = jobLauncher.run(kopisDailyJob, params);

        assertThat(restarted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        verify(kopisTicketExtractionServiceSpy, never())
                .stage(any(), any());

        assertThat(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, targetDate, KopisOutboundItemStatus.SENT))
                .isEqualTo(1);
        assertThat(ticketListLogsByStatus(KopisTransmissionStatus.SUCCESS))
                .as("재시도 성공 시 새 SUCCESS 로그가 추가된다")
                .hasSize(1);
        assertThat(ticketListLogsByStatus(KopisTransmissionStatus.FAIL))
                .as("이전 실패 로그는 감사 이력으로 그대로 남아있어야 한다")
                .hasSize(1);
    }

    // ── 헬퍼 ──────────────────────────────────────────────────────────

    private JobParameters fixedParams(String testCase) {
        // batch_job_instance 등 메타테이블은 도메인 테이블과 달리 @BeforeEach에서 비우지 않으므로
        // (ddl-auto=create-drop 대상이 아님 + 다른 테스트의 재시작 이력과도 무관해야 함), 반복 실행 시
        // 이전 실행의 JobInstance와 절대 겹치지 않도록 매 테스트 메서드 호출마다 새 값을 받는다.
        return new JobParametersBuilder()
                .addString("testCase", testCase)
                .addLong("runId", System.nanoTime())
                .toJobParameters();
    }

    private List<Long> stagedSortKeys(KopisOutboundItemStatus status) {
        return kopisOutboundItemRepository
                .findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                        KopisOutboundGubun.TICKET_LIST, targetDate, status, PageRequest.of(0, 100))
                .stream().map(KopisOutboundItem::getSortKey).toList();
    }

    private List<KopisTransmissionLog> ticketListLogsByStatus(KopisTransmissionStatus status) {
        return kopisTransmissionLogRepository.findAll().stream()
                .filter(l -> l.getGubun() == KopisOutboundGubun.TICKET_LIST && l.getStatus() == status)
                .toList();
    }

    private BatchStatus stepStatus(JobExecution execution, String stepName) {
        return execution.getStepExecutions().stream()
                .filter(se -> se.getStepName().equals(stepName))
                .findFirst()
                .map(StepExecution::getStatus)
                .orElseThrow(() -> new IllegalStateException("Step 실행 기록을 찾을 수 없습니다: " + stepName));
    }

    private Member createMember() {
        return memberRepository.save(Member.builder()
                .email("kopis-job-restart-test-" + System.nanoTime() + "@test.com")
                .nickName("배치재시작테스트")
                .memberType(MemberType.AUDIENCE)
                .loginType(LoginType.LOCAL)
                .build());
    }

    private Performance createPerformance() {
        Performance performance = Performance.builder()
                .title("배치 재시작 통합테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(10))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        performance.updateKopisSendInfo(true, null, null, null); // 전송 on인 공연만 배치 대상
        return performanceRepository.save(performance);
    }

    private TicketDate createTicketDate(Performance performance) {
        return ticketDateRepository.save(TicketDate.builder()
                .season(seasonRepository.save(SeasonFixture.first(performance)))
                .enableDate(LocalDateTime.now().plusDays(10))
                .amountLeft(100L)
                .build());
    }

    private Order createPaidOrder(Member member, Performance performance, TicketDate ticketDate) {
        Order order = Order.builder()
                .member(member)
                .paymentKey("kopis-job-restart-test-payment-" + System.nanoTime())
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(TicketOrderStatus.SUCCESS)
                .build();
        order.confirmSuccess();
        order.recordPaidAmount(UNIT_PRICE);
        order.updatePaidAt(targetDate.atTime(10, 0));
        order = orderRepository.save(order);

        ticketPurChaseLogRepository.save(TicketPurChaseLog.builder()
                .order(order)
                .unitPrice(UNIT_PRICE)
                .ticketType(TicketType.NORMAL)
                .count(1L)
                .build());

        return order;
    }

    /** retry(Exception.class)에 걸리지 않도록 일부러 Exception이 아닌 Error로 하드 실패를 흉내낸다(재시도 없이 즉시 Step 실패). */
    static class TestInducedHardFailure extends Error {
        TestInducedHardFailure(String message) {
            super(message);
        }
    }

    @TestConfiguration
    static class TestSupportConfig {

        @Bean
        public FailureSwitch failureSwitch() {
            return new FailureSwitch();
        }

        // Mockito doThrow/doAnswer 체이닝으로 "첫 호출만 실패, 재시작부터는 성공"을 흉내내려 했으나
        // 파티션 재시작 경로에서 재현 불가한 원인으로 신뢰할 수 없었다(동일 스텁이 재시작 시에도 매번
        // "첫 호출" 취급됐다). 그래서 조건 분기를 평범한 가변 필드(FailureSwitch)로 직접 구현한
        // 서브클래스를 스파이로 감싼다 — 호출 횟수 검증(verify)은 그대로 쓰고 싶어서 스파이는 유지한다.
        @Primary
        @Bean
        public KopisTicketExtractionService kopisTicketExtractionServiceSpy(
                OrderPort orderPort,
                TicketPurchaseLogPort ticketPurchaseLogPort,
                KopisPort kopisPort,
                TicketAccountService ticketAccountService,
                KopisTicketItemMapper kopisTicketItemMapper,
                ObjectMapper objectMapper,
                FailureSwitch failureSwitch) {
            KopisTicketExtractionService real = new KopisTicketExtractionService(
                    orderPort, ticketPurchaseLogPort, kopisPort, ticketAccountService,
                    kopisTicketItemMapper, objectMapper) {
                @Override
                public void stage(Long orderId, java.time.LocalDate targetDate) {
                    if (orderId.equals(failureSwitch.failingOrderId)) {
                        throw new TestInducedHardFailure("의도적 하드 실패(테스트) — orderId=" + orderId);
                    }
                    if (orderId.equals(failureSwitch.transientFailingOrderId)
                            && failureSwitch.transientFailuresLeft.getAndDecrement() > 0) {
                        throw new IllegalStateException("의도적 일시 실패(테스트) — orderId=" + orderId);
                    }
                    super.stage(orderId, targetDate);
                }
            };
            return Mockito.spy(real);
        }

        /** 테스트가 직접 켜고 끄는 실패 스위치 — Mockito 스텁 상태와 무관하게 동작한다. */
        static class FailureSwitch {
            volatile Long failingOrderId;
            /** 이 주문은 transientFailuresLeft 횟수만큼만 Exception으로 실패하고 그 뒤로는 성공한다. */
            volatile Long transientFailingOrderId;
            final AtomicInteger transientFailuresLeft = new AtomicInteger();
        }

        @Primary
        @Bean
        public KopisrestClient kopisrestClientMock() {
            return Mockito.mock(KopisrestClient.class);
        }
    }
}
