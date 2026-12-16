package com.yeogong.demo.outbox.batch;

import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code stalledInboxEventJob}을 실제 Postgres 위에서 {@link JobLauncher}로 실행해, 처리권이 만료된 RECEIVED만 타입과
 * 관계없이 FAILED로 바뀌고 처리 중·완료 행은 그대로인지 확인한다. 파티션 경계에 걸리도록 대상 행을 여러 개 만든다.
 *
 * <p>로컬에 Postgres(5432)·Redis(6379)·RabbitMQ(5672)가 떠 있어야 한다.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
// KopisDailyJobRestartIntegrationTest와 동일한 이유 — test 프로파일은 배치 메타 테이블을 만들지 않는다
// (liquibase 비활성 + BatchTotalConfig의 @EnableBatchProcessing이 Boot 배치 자동 설정을 꺼서
// spring.batch.jdbc.initialize-schema도 안 먹음). JobLauncher로 실제 실행하므로 기본 스키마 스크립트를 직접 적용한다.
@Sql(scripts = "classpath:org/springframework/batch/core/schema-postgresql.sql",
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS,
        config = @SqlConfig(errorMode = SqlConfig.ErrorMode.CONTINUE_ON_ERROR))
@DisplayName("stalledInboxEventJob — 멈춘 RECEIVED를 FAILED로 전환")
class StalledInboxEventJobIntegrationTest {

    // 전체 컨텍스트 기동 시 바로 외부·대량 조회를 하는 빈 — 배치 검증과 무관해 mock 처리한다.
    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private JobLauncher jobLauncher;
    @Autowired @Qualifier("stalledInboxEventJob") private Job stalledInboxEventJob;
    @Autowired private InboxEventRepository inboxEventRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final List<UUID> eventIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        eventIds.forEach(eventId -> jdbcTemplate.update("DELETE FROM inbox_event WHERE event_id = ?", eventId));
    }

    @Test
    @DisplayName("처리권이 만료된 RECEIVED는 재실행 허용 여부와 관계없이 FAILED가 되고, 처리 중·DONE·FAILED 행은 그대로다")
    void stalledReceived_allTypesBecomeFailed() throws Exception {
        List<UUID> stalled = new ArrayList<>();
        OutboxEventType[] types = {OutboxEventType.TICKET_NOTIFICATION, OutboxEventType.TICKET_MAIL,
                OutboxEventType.MEMBER_UPDATE, OutboxEventType.USER_LOG_BATCH, OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC};
        for (int i = 0; i < 10; i++) {
            UUID eventId = begin(types[i % types.length]);
            expireLease(eventId);
            stalled.add(eventId);
        }
        UUID processing = begin(OutboxEventType.TICKET_NOTIFICATION);
        UUID done = begin(OutboxEventType.MEMBER_UPDATE);
        inboxEventRepository.markDone(done);
        UUID failed = begin(OutboxEventType.TICKET_MAIL);
        inboxEventRepository.markFailed(failed, "원래 실패 사유");

        JobExecution execution = jobLauncher.run(stalledInboxEventJob,
                new JobParametersBuilder().addLong("runId", System.nanoTime()).toJobParameters());

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        stalled.forEach(eventId -> {
            assertThat(status(eventId)).isEqualTo("FAILED");
            assertThat(failureReason(eventId)).isEqualTo(StalledInboxEventBatchConfig.FAILURE_REASON);
        });
        assertThat(status(processing)).isEqualTo("RECEIVED");
        assertThat(status(done)).isEqualTo("DONE");
        assertThat(failureReason(failed)).isEqualTo("원래 실패 사유");
    }

    @Test
    @DisplayName("대상이 없으면 빈 파티션으로 바로 끝난다")
    void noStalledRows_completes() throws Exception {
        UUID processing = begin(OutboxEventType.MEMBER_UPDATE);

        JobExecution execution = jobLauncher.run(stalledInboxEventJob,
                new JobParametersBuilder().addLong("runId", System.nanoTime()).toJobParameters());

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(status(processing)).isEqualTo("RECEIVED");
    }

    private UUID begin(OutboxEventType type) {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, type, "{}", LocalDateTime.now());
        eventIds.add(eventId);
        return eventId;
    }

    private void expireLease(UUID eventId) {
        jdbcTemplate.update("UPDATE inbox_event SET lease_until = now() - interval '1 minute' WHERE event_id = ?", eventId);
    }

    private String status(UUID eventId) {
        return jdbcTemplate.queryForObject("SELECT status FROM inbox_event WHERE event_id = ?", String.class, eventId);
    }

    private String failureReason(UUID eventId) {
        return jdbcTemplate.queryForObject("SELECT failure_reason FROM inbox_event WHERE event_id = ?", String.class, eventId);
    }
}
