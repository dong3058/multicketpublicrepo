package com.yeogong.demo.outbox.repository;

import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEventType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * outbox 큐 소비측(RabbitMqManager)이 이벤트 id 기준으로 중복 실행을 막는 데 쓰는 저장소.
 * 하나의 원자적 upsert로 처리권(lease)을 잡는다({@link #tryBeginProcessing}) — 처음 보는 이벤트,
 * 실패(FAILED)한 이벤트, 처리권이 만료된 RECEIVED 이벤트만 잡을 수 있고, DONE/IGNORED이거나 다른
 * 소비자가 처리권을 쥔 채 처리 중(RECEIVED, lease_until이 미래)이면 {@code ON CONFLICT ... WHERE}가
 * 거짓이 되어 Postgres가 아무것도 갱신하지 않고 RETURNING도 비워서 돌려준다.
 *
 * <p>예전 조건({@code status <> 'DONE'})은 RECEIVED도 통과시켜, 폴링 재발행·브로커 재전달로 같은
 * 이벤트가 두 소비자(또는 한 배치 안)에 동시에 들어오면 둘 다 실행됐다. 처리 중인 소비자가 죽고 처리권이
 * 남은 사이에 재전달이 오면 건너뛰어 RECEIVED로 멈춘다 — 이 건은 처리권 만료 뒤 관리자가 재실행·확인 처리한다
 * ({@link #tryAcquireForRetry}).</p>
 *
 * <p>SettlementJdbcRepository/UserLogJdbcRepository와 동일하게 순수 JdbcTemplate으로 구현한다 —
 * Spring Data JPA의 {@code @Modifying} native query는 {@code RETURNING} 결과 반환을 표준으로
 * 지원하지 않는다.</p>
 */
@Repository
@RequiredArgsConstructor
public class InboxEventRepository {

    private final JdbcTemplate jdbcTemplate;

    /**
     * 처리권 유효 시간. 처리 중에 만료되면 다른 소비자가 같은 이벤트를 다시 잡을 수 있으므로, 한 배치(최대 15건)
     * 처리 시간보다 길어야 한다.
     */
    public static final Duration PROCESSING_LEASE = Duration.ofMinutes(5);

    // lease_until이 NULL인 RECEIVED는 이 컬럼이 생기기 전에 만들어진 행이라 만료된 것으로 본다(예전과 같이 재전달 시 진행).
    private static final String TRY_BEGIN_PROCESSING_SQL = """
            INSERT INTO inbox_event (event_id, event_type, payload, status, lease_until, occurred_at, create_date, update_date)
            VALUES (?, ?, ?, 'RECEIVED', now() + (? * interval '1 second'), ?, now(), now())
            ON CONFLICT (event_id) DO UPDATE
                SET status = 'RECEIVED', lease_until = EXCLUDED.lease_until, update_date = now()
            WHERE inbox_event.status = 'FAILED'
               OR (inbox_event.status = 'RECEIVED'
                   AND (inbox_event.lease_until IS NULL OR inbox_event.lease_until < now()))
            RETURNING id
            """;

    /**
     * @return true면 처리권을 잡았으니 처리를 진행한다(최초 수신, 실패 후 재시도, 만료된 처리권 회수).
     *         false면 이미 DONE/IGNORED이거나 다른 소비자가 처리 중이므로 스킵한다.
     */
    @Transactional
    public boolean tryBeginProcessing(UUID eventId, OutboxEventType eventType, String payload, LocalDateTime occurredAt) {
        List<Long> ids = jdbcTemplate.query(TRY_BEGIN_PROCESSING_SQL,
                (rs, rowNum) -> rs.getLong("id"),
                eventId, eventType.name(), payload, PROCESSING_LEASE.toSeconds(), Timestamp.valueOf(occurredAt));
        return !ids.isEmpty();
    }

    // 알림 이벤트 전용 — 처리권 upsert와 알림 기록 INSERT를 한 문장으로 묶는다. 알림 기록 id는 inbox 행 id를 그대로 쓰므로,
    // 재시도로 같은 inbox를 다시 잡으면 같은 id가 이미 있어 ON CONFLICT로 건너뛴다(처음 잡은 시점의 기록 하나만 남는다).
    // 처리권을 못 잡으면(RETURNING 빈 결과) 알림 기록 INSERT도 0행이다.
    private static final String TRY_BEGIN_ALARM_PROCESSING_SQL = """
            WITH inbox AS (
                INSERT INTO inbox_event (event_id, event_type, payload, status, lease_until, occurred_at, create_date, update_date)
                VALUES (?, ?, ?, 'RECEIVED', now() + (? * interval '1 second'), ?, now(), now())
                ON CONFLICT (event_id) DO UPDATE
                    SET status = 'RECEIVED', lease_until = EXCLUDED.lease_until, update_date = now()
                WHERE inbox_event.status = 'FAILED'
                   OR (inbox_event.status = 'RECEIVED'
                       AND (inbox_event.lease_until IS NULL OR inbox_event.lease_until < now()))
                RETURNING id
            ), alarm AS (
                INSERT INTO alarm_history (id, member_id, subject, body, source_type, source_id, is_read, create_date, update_date)
                SELECT inbox.id, ?, ?, ?, ?, ?, FALSE, now(), now()
                  FROM inbox
                ON CONFLICT (id) DO NOTHING
            )
            SELECT id FROM inbox
            """;

    /**
     * {@link #tryBeginProcessing}과 같은 기준으로 처리권을 잡으면서, 처음 잡는 순간 그 inbox id로 알림 기록을 함께 만든다.
     *
     * @return true면 처리권을 잡았으니 발송을 진행한다. 알림 기록은 이 시점에 반드시 있다
     */
    @Transactional
    public boolean tryBeginAlarmProcessing(UUID eventId, OutboxEventType eventType, String payload,
                                           LocalDateTime occurredAt, AlarmNotificationEvent alarm) {
        List<Long> ids = jdbcTemplate.query(TRY_BEGIN_ALARM_PROCESSING_SQL,
                (rs, rowNum) -> rs.getLong("id"),
                eventId, eventType.name(), payload, PROCESSING_LEASE.toSeconds(), Timestamp.valueOf(occurredAt),
                alarm.recipientMemberId(), alarm.subject(), alarm.body(), alarm.sourceType().name(), alarm.sourceId());
        return !ids.isEmpty();
    }

    /** inbox 행 id — 알림 이벤트에서는 그 알림 기록의 id와 같다. */
    public Optional<Long> findIdByEventId(UUID eventId) {
        return jdbcTemplate.query("SELECT id FROM inbox_event WHERE event_id = ?",
                (rs, rowNum) -> rs.getLong("id"), eventId).stream().findFirst();
    }

    /**
     * DLQ에 도착한 이벤트를 FAILED로 확정하고 사유 앞에 {@code note}를 붙인다. 처리 도중 소비자가 죽거나 FAILED 기록마저
     * 실패해 RECEIVED로 남은 행도 여기서 FAILED가 된다. DONE/IGNORED는 건드리지 않는다.
     *
     * @return 바뀐 행의 최종 실패 사유. 대상 행이 없으면(아직 inbox 행이 없거나 이미 끝남) 비어 있다
     */
    @Transactional
    public Optional<String> markDeadLettered(UUID eventId, String note) {
        return jdbcTemplate.query("""
                UPDATE inbox_event
                SET status = 'FAILED',
                    failure_reason = CASE WHEN failure_reason IS NULL THEN ? ELSE ? || ' | ' || failure_reason END,
                    lease_until = NULL, update_date = now()
                WHERE event_id = ? AND status IN ('RECEIVED', 'FAILED')
                RETURNING failure_reason
                """,
                (rs, rowNum) -> rs.getString("failure_reason"), note, note, eventId).stream().findFirst();
    }

    /**
     * 관리자가 원본 도메인(정산)의 결과를 직접 정정할 때 inbox 상태를 그에 맞춰 바꾼다. 처리 중인(처리권이 유효한) RECEIVED는
     * 건드리지 않는다.
     *
     * @return 바뀐 행 수
     */
    @Transactional
    public int overrideStatus(UUID eventId, InboxEventStatus status, String reason) {
        return jdbcTemplate.update("""
                UPDATE inbox_event
                SET status = ?, failure_reason = COALESCE(?, failure_reason), lease_until = NULL, update_date = now()
                WHERE event_id = ?
                  AND (status <> 'RECEIVED' OR lease_until IS NULL OR lease_until < now())
                """,
                status.name(), reason, eventId);
    }

    /**
     * 관리자 재실행용 — FAILED이거나 처리권이 만료된 RECEIVED(처리 도중 소비자가 죽어 멈춘 이벤트)만 처리권을 잡는다.
     * 다른 소비자가 처리 중이거나 이미 DONE/IGNORED면 false.
     */
    @Transactional
    public boolean tryAcquireForRetry(UUID eventId) {
        return jdbcTemplate.update("""
                UPDATE inbox_event
                SET status = 'RECEIVED', lease_until = now() + (? * interval '1 second'), update_date = now()
                WHERE event_id = ?
                  AND (status = 'FAILED' OR (status = 'RECEIVED' AND (lease_until IS NULL OR lease_until < now())))
                """,
                PROCESSING_LEASE.toSeconds(), eventId) == 1;
    }

    @Transactional
    public void markDone(UUID eventId) {
        jdbcTemplate.update(
                "UPDATE inbox_event SET status = 'DONE', lease_until = NULL, update_date = now() WHERE event_id = ?",
                eventId);
    }

    // 처리 시도가 실패할 때마다 호출된다 — 재시도가 아직 남아 있어도 일단 FAILED로 남기고 처리권을 놓는다
    // (다음 시도가 tryBeginProcessing으로 다시 잡고, 성공하면 markDone이 덮어쓴다).
    @Transactional
    public void markFailed(UUID eventId, String failureReason) {
        jdbcTemplate.update(
                "UPDATE inbox_event SET status = 'FAILED', failure_reason = ?, lease_until = NULL, update_date = now() WHERE event_id = ?",
                failureReason, eventId);
    }

    // outboxEventQueue를 거치지 않고 DLQ로 직접 발행된 메시지(예: FcmService의 영구 무효 FCM 토큰
    // 처리) 전용 — 대응하는 outbox_event row가 없어 tryBeginProcessing의 upsert 대상이 아니므로,
    // 새 event_id를 발급해 곧바로 FAILED row를 하나 만든다. 원본이 outbox를 거치지 않았으므로
    // 재전달로 다시 이 메서드가 호출될 일이 없다 — 있다면 그때마다 새 row가 생긴다(의도된 동작).
    @Transactional
    public void recordDirectFailure(UUID eventId, OutboxEventType eventType, String payload, String failureReason) {
        jdbcTemplate.update("""
                INSERT INTO inbox_event
                    (event_id, event_type, payload, status, failure_reason, occurred_at, create_date, update_date)
                VALUES (?, ?, ?, 'FAILED', ?, now(), now(), now())
                """,
                eventId, eventType.name(), payload, failureReason);
    }

    /**
     * DB 기준 현재 시각. 처리권(lease_until)은 DB의 now()로 정해지므로, 멈춘 행을 고르는 기준 시각도 JVM 시계가 아니라
     * DB 시계로 잡아야 두 시계·시간대 차이로 대상이 빠지거나 더 들어가지 않는다.
     */
    public LocalDateTime currentDbTime() {
        return jdbcTemplate.queryForObject("SELECT LOCALTIMESTAMP", Timestamp.class).toLocalDateTime();
    }

    /**
     * 처리 도중 멈춘 RECEIVED(처리권 만료) 행의 id 범위 — 멈춘 inbox 정리 배치(stalledInboxEventJob)가 파티션을 나누는 데 쓴다.
     * lease_until이 NULL인 RECEIVED는 이 컬럼이 생기기 전 행이라 만료된 것으로 본다(처리권 쿼리와 같은 기준).
     *
     * @return 대상이 없으면 minId·maxId 모두 null
     */
    public IdRange findStalledReceivedIdRange(LocalDateTime cutoff) {
        return jdbcTemplate.queryForObject("""
                SELECT MIN(id) AS min_id, MAX(id) AS max_id
                FROM inbox_event
                WHERE status = 'RECEIVED' AND (lease_until IS NULL OR lease_until < ?)
                """,
                (rs, rowNum) -> new IdRange((Long) rs.getObject("min_id"), (Long) rs.getObject("max_id")),
                Timestamp.valueOf(cutoff));
    }

    /**
     * 주어진 id 중 지금도 RECEIVED이고 처리권이 만료된 행만 FAILED로 바꾼다. 배치가 읽은 뒤 소비자가 다시 처리권을 잡았거나
     * 끝낸 행은 조건에서 빠지므로 건드리지 않는다.
     *
     * @return 바꾼 행 수
     */
    @Transactional
    public int failStalledReceived(List<Long> ids, String failureReason) {
        if (ids.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        List<Object> args = new java.util.ArrayList<>();
        args.add(failureReason);
        args.addAll(ids);
        return jdbcTemplate.update("""
                UPDATE inbox_event
                SET status = 'FAILED', failure_reason = ?, lease_until = NULL, update_date = now()
                WHERE id IN (%s)
                  AND status = 'RECEIVED'
                  AND (lease_until IS NULL OR lease_until < now())
                """.formatted(placeholders), args.toArray());
    }

    public record IdRange(Long minId, Long maxId) {
    }
}
