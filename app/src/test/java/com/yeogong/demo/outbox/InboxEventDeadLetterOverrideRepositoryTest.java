package com.yeogong.demo.outbox;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link InboxEventRepository}의 DLQ 도착 확정({@code markDeadLettered})과 관리자 결과 정정용 상태 덮어쓰기
 * ({@code overrideStatus}) — 상태·처리권 조건이 SQL에 있어 실제 Postgres로 본다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@DisplayName("InboxEventRepository — DLQ 도착 확정·관리자 정정")
class InboxEventDeadLetterOverrideRepositoryTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private InboxEventRepository repository;

    @BeforeEach
    void setUp() {
        repository = new InboxEventRepository(jdbcTemplate);
    }

    private UUID begin() {
        UUID eventId = UUID.randomUUID();
        repository.tryBeginProcessing(eventId, OutboxEventType.SETTLEMENT_TRANSFER, "{}", LocalDateTime.now());
        return eventId;
    }

    private Map<String, Object> row(UUID eventId) {
        return jdbcTemplate.queryForMap(
                "SELECT status, failure_reason, lease_until FROM inbox_event WHERE event_id = ?", eventId);
    }

    @Test
    @DisplayName("markDeadLettered — 처리 도중 멈춘 RECEIVED도 FAILED로 확정하고 사유를 남기며 처리권을 놓는다")
    void markDeadLettered_received() {
        UUID eventId = begin();

        assertThat(repository.markDeadLettered(eventId, "DLQ 도착(rejected)")).contains("DLQ 도착(rejected)");

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("lease_until")).isNull();
    }

    @Test
    @DisplayName("markDeadLettered — 이미 FAILED면 기존 사유 앞에 붙인다")
    void markDeadLettered_failed_prependsNote() {
        UUID eventId = begin();
        repository.markFailed(eventId, "이니시스 거절");

        assertThat(repository.markDeadLettered(eventId, "[확인요망]")).contains("[확인요망] | 이니시스 거절");
    }

    @Test
    @DisplayName("markDeadLettered — DONE이거나 행이 없으면 바꾸지 않고 빈 값")
    void markDeadLettered_doneOrMissing_empty() {
        UUID done = begin();
        repository.markDone(done);

        assertThat(repository.markDeadLettered(done, "x")).isEmpty();
        assertThat(row(done).get("status")).isEqualTo("DONE");
        assertThat(repository.markDeadLettered(UUID.randomUUID(), "x")).isEmpty();
    }

    @Test
    @DisplayName("overrideStatus — FAILED를 DONE으로 바꾸고 사유를 남긴다")
    void overrideStatus_failedToDone() {
        UUID eventId = begin();
        repository.markFailed(eventId, "통신 오류");

        assertThat(repository.overrideStatus(eventId, InboxEventStatus.DONE, "[관리자 정정 → REQUESTED] 지급 확인")).isEqualTo(1);

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("DONE");
        assertThat(row.get("failure_reason")).isEqualTo("[관리자 정정 → REQUESTED] 지급 확인");
    }

    @Test
    @DisplayName("overrideStatus — 사유가 null이면 기존 실패 사유를 유지한다")
    void overrideStatus_nullReason_keepsReason() {
        UUID eventId = begin();
        repository.markFailed(eventId, "통신 오류");

        repository.overrideStatus(eventId, InboxEventStatus.DONE, null);

        assertThat(row(eventId).get("failure_reason")).isEqualTo("통신 오류");
    }

    @Test
    @DisplayName("overrideStatus — 처리권이 유효한 RECEIVED(처리 중)는 건드리지 않고 0행")
    void overrideStatus_activeLease_zero() {
        UUID eventId = begin();

        assertThat(repository.overrideStatus(eventId, InboxEventStatus.FAILED, "x")).isZero();
        assertThat(row(eventId).get("status")).isEqualTo("RECEIVED");
    }
}
