package com.yeogong.demo.outbox;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 도메인 변경과 같은 트랜잭션 안에서 적재되는 Outbox 레코드. 커밋 자체가 곧 "이 이벤트는 언젠가
 * 반드시 발행된다"는 보장이 된다({@link OutboxEventPublisher} 참고).
 *
 * <p><b>임시(fix/cdcToDataPollingTemp 브랜치):</b> 원래는 이 테이블을 애플리케이션이 다시 조회하지
 * 않고 CDC(Debezium, {@code OutboxCdcEngine} — 현재 주석 처리됨)가 WAL을 직접 읽어 발행했다. 지금은
 * {@code OutboxPollingScheduler}가 30초마다 이 테이블을 직접 폴링해 발행하므로, "이미 발행했는지"를
 * 표시할 {@link #publishedAt}이 필요해졌다 — CDC는 WAL을 커밋 순서로 한 번만 스트리밍해 이 표시가
 * 필요 없었지만, 폴링은 테이블을 반복 조회하므로 없으면 매번 전체 row를 다시 발행하게 된다.</p>
 */
@Entity
@Table(name = "outbox_event")
@Getter
@NoArgsConstructor
public class OutboxEvent extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // MQ 발행 시에도, 소비측 inbox_event 중복 실행 방지에도 그대로 이어지는 이벤트 고유 식별자.
    @Column(nullable = false, unique = true)
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private OutboxEventType eventType;

    // 원본 이벤트 레코드(예: MemberUpdateEvent)를 JSON으로 직렬화한 값.
    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    private LocalDateTime occurredAt;

    // 임시(fix/cdcToDataPollingTemp) — OutboxPollingScheduler가 발행 성공 직후 이 시각을 채운다.
    // NULL이면 아직 발행 전이라는 뜻이고, 그 기준으로 폴링 대상을 좁힌다(idx_outbox_event_unpublished).
    private LocalDateTime publishedAt;

    @Builder
    public OutboxEvent(UUID eventId, OutboxEventType eventType, String payload) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.payload = payload;
        this.occurredAt = LocalDateTime.now();
    }

    // 임시(fix/cdcToDataPollingTemp) — OutboxPollingScheduler 전용. CDC(OutboxCdcEngine)가 되돌아오면
    // 이 필드/메서드도 함께 되돌린다(자세한 배경은 docs/OUTBOX_CDC_FLOW_DEV.md 참고).
    public void markPublished() {
        this.publishedAt = LocalDateTime.now();
    }
}
