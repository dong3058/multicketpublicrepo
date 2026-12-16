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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link InboxEventRepository#tryBeginProcessing} 처리권(lease) upsert 검증 — {@code ON CONFLICT ...
 * WHERE} 조건부 동작 자체가 핵심이라 Mockito로는 검증할 수 없고 실제 Postgres가
 * 필요하다(task.md outbox 3번).
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@DisplayName("InboxEventRepository — 이벤트 id 기준 중복 실행 방지")
class InboxEventRepositoryTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private InboxEventRepository inboxEventRepository;

    @BeforeEach
    void setUp() {
        inboxEventRepository = new InboxEventRepository(jdbcTemplate);
    }

    @Test
    @DisplayName("처음 보는 이벤트 id는 진행을 허용한다(RECEIVED로 신규 insert)")
    void tryBeginProcessing_firstTime_allowsProcessing() {
        boolean result = inboxEventRepository.tryBeginProcessing(
                UUID.randomUUID(), OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("다른 소비자가 처리권을 쥐고 처리 중(RECEIVED, lease 유효)이면 재전달을 건너뛴다")
    void tryBeginProcessing_receivedWithActiveLease_skips() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        boolean duplicate = inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        assertThat(duplicate).isFalse();
    }

    @Test
    @DisplayName("처리권이 만료된 RECEIVED 이벤트는 다시 잡을 수 있다")
    void tryBeginProcessing_receivedWithExpiredLease_allows() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        expireLease(eventId);

        boolean reacquired = inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        assertThat(reacquired).isTrue();
    }

    @Test
    @DisplayName("lease 컬럼이 생기기 전 RECEIVED 행(lease_until NULL)은 재전달 시 진행을 허용한다")
    void tryBeginProcessing_receivedWithoutLease_allows() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        jdbcTemplate.update("UPDATE inbox_event SET lease_until = NULL WHERE event_id = ?", eventId);

        assertThat(inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now())).isTrue();
    }

    @Test
    @DisplayName("실패(FAILED)한 이벤트는 다시 잡을 수 있고, 잡은 뒤엔 다른 재전달이 건너뛴다")
    void tryBeginProcessing_failed_allowsOnceThenBlocks() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        inboxEventRepository.markFailed(eventId, "오류");

        boolean first = inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        boolean second = inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(statusOf(eventId)).isEqualTo("RECEIVED");
    }

    @Test
    @DisplayName("관리자가 확인 처리(IGNORED)한 이벤트는 재전달돼도 진행하지 않는다")
    void tryBeginProcessing_ignored_skips() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        jdbcTemplate.update("UPDATE inbox_event SET status = 'IGNORED' WHERE event_id = ?", eventId);

        assertThat(inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now())).isFalse();
    }

    @Test
    @DisplayName("관리자 재실행 처리권은 FAILED이면 잡히고, 잡은 뒤(처리권 유효)엔 다시 잡히지 않는다")
    void tryAcquireForRetry_fromFailed() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        assertThat(inboxEventRepository.tryAcquireForRetry(eventId)).isFalse();

        inboxEventRepository.markFailed(eventId, "오류");
        assertThat(inboxEventRepository.tryAcquireForRetry(eventId)).isTrue();
        assertThat(inboxEventRepository.tryAcquireForRetry(eventId)).isFalse();
    }

    @Test
    @DisplayName("처리 도중 멈춘 RECEIVED(처리권 만료)도 관리자 재실행 처리권을 잡을 수 있다")
    void tryAcquireForRetry_fromStalledReceived() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        expireLease(eventId);

        assertThat(inboxEventRepository.tryAcquireForRetry(eventId)).isTrue();
        assertThat(statusOf(eventId)).isEqualTo("RECEIVED");
    }

    @Test
    @DisplayName("DONE 이벤트는 관리자 재실행 처리권을 잡을 수 없다")
    void tryAcquireForRetry_done_false() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        inboxEventRepository.markDone(eventId);

        assertThat(inboxEventRepository.tryAcquireForRetry(eventId)).isFalse();
    }

    @Test
    @DisplayName("markDone으로 완료 표시된 이벤트가 재전달되면 진행을 허용하지 않는다(진짜 중복)")
    void tryBeginProcessing_alreadyDone_skipsAsDuplicate() {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        inboxEventRepository.markDone(eventId);

        boolean duplicate = inboxEventRepository.tryBeginProcessing(
                eventId, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());

        assertThat(duplicate).isFalse();
    }

    @Test
    @DisplayName("서로 다른 이벤트 id는 서로 영향을 주지 않는다")
    void tryBeginProcessing_differentEventIds_areIndependent() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(first, OutboxEventType.MEMBER_UPDATE, "{}", LocalDateTime.now());
        inboxEventRepository.markDone(first);

        boolean secondResult = inboxEventRepository.tryBeginProcessing(
                second, OutboxEventType.MEMBER_DELETE, "{}", LocalDateTime.now());

        assertThat(secondResult).isTrue();
    }

    @Test
    @DisplayName("findStalledReceivedIdRange는 처리권이 만료된 RECEIVED의 id 범위만 돌려주고, 없으면 null 범위다")
    void findStalledReceivedIdRange_onlyExpiredReceived() {
        UUID stalled = begin(OutboxEventType.TICKET_MAIL);
        expireLease(stalled);
        begin(OutboxEventType.MEMBER_UPDATE); // 처리 중(처리권 유효)
        Long stalledId = idOf(stalled);

        LocalDateTime dbNow = inboxEventRepository.currentDbTime();
        InboxEventRepository.IdRange range = inboxEventRepository.findStalledReceivedIdRange(dbNow);

        assertThat(range.minId()).isLessThanOrEqualTo(stalledId);
        assertThat(range.maxId()).isGreaterThanOrEqualTo(stalledId);
        assertThat(inboxEventRepository.findStalledReceivedIdRange(dbNow.minusYears(10)))
                .isEqualTo(new InboxEventRepository.IdRange(null, null));
    }

    @Test
    @DisplayName("failStalledReceived는 주어진 id 중 지금도 RECEIVED이고 처리권이 만료된 행만 FAILED로 바꾼다(타입 무관)")
    void failStalledReceived_onlyStillStalledRows() {
        UUID stalledMail = begin(OutboxEventType.TICKET_MAIL);
        expireLease(stalledMail);
        UUID stalledMember = begin(OutboxEventType.MEMBER_UPDATE);
        expireLease(stalledMember);
        UUID processing = begin(OutboxEventType.TICKET_NOTIFICATION);
        UUID done = begin(OutboxEventType.MEMBER_UPDATE);
        inboxEventRepository.markDone(done);

        int changed = inboxEventRepository.failStalledReceived(
                java.util.List.of(idOf(stalledMail), idOf(stalledMember), idOf(processing), idOf(done)), "멈춤");

        assertThat(changed).isEqualTo(2);
        assertThat(statusOf(stalledMail)).isEqualTo("FAILED");
        assertThat(statusOf(stalledMember)).isEqualTo("FAILED");
        assertThat(statusOf(processing)).isEqualTo("RECEIVED");
        assertThat(statusOf(done)).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT failure_reason FROM inbox_event WHERE event_id = ?", String.class, stalledMail)).isEqualTo("멈춤");
        assertThat(inboxEventRepository.failStalledReceived(java.util.List.of(), "멈춤")).isZero();
    }

    private Long idOf(UUID eventId) {
        return jdbcTemplate.queryForObject("SELECT id FROM inbox_event WHERE event_id = ?", Long.class, eventId);
    }

    private UUID begin(OutboxEventType type) {
        UUID eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, type, "{}", LocalDateTime.now());
        return eventId;
    }

    private void expireLease(UUID eventId) {
        jdbcTemplate.update("UPDATE inbox_event SET lease_until = now() - interval '1 minute' WHERE event_id = ?", eventId);
    }

    private String statusOf(UUID eventId) {
        return jdbcTemplate.queryForObject("SELECT status FROM inbox_event WHERE event_id = ?", String.class, eventId);
    }
}
