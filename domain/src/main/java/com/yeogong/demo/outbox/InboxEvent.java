package com.yeogong.demo.outbox;

import com.yeogong.demo.outbox.exception.InvalidInboxEventStatusTransitionException;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * outboxEventQueue 소비측이 이벤트 id 기준으로 중복 실행을 막고, 실패 이력을 관리자가 조회/재실행할
 * 수 있게 남기는 기록. RabbitMqManager의 정상 처리 경로(tryBeginProcessing/markDone/markFailed)는
 * 전부 {@link InboxEventRepository}의 원자적 upsert(native query)로만 이 row를 갱신하고, 이 엔티티는
 * 조회(관리자 목록/상세) 및 관리자 조작(acknowledge — FAILED→IGNORED)에서만 JPA로 직접 다룬다.
 */
@Entity
@Table(name = "inbox_event")
@Getter
@NoArgsConstructor
public class InboxEvent extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private OutboxEventType eventType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InboxEventStatus status;

    private LocalDateTime occurredAt;

    @Column(columnDefinition = "TEXT")
    private String failureReason;

    // 처리권 만료 시각. RECEIVED일 때만 의미가 있고, 갱신은 InboxEventRepository의 native query만 한다.
    private LocalDateTime leaseUntil;

    // 관리자 재실행·확인 처리 대상은 멈춘 이벤트다 — DLQ 재시도까지 소진된 FAILED, 그리고 처리 도중 소비자가 죽어
    // RECEIVED로 남은 이벤트(그 사이 들어온 재전달은 처리권이 살아 있어 건너뛰므로 다시 처리될 길이 없다).
    // 여기서는 상태만 먼저 거른다. RECEIVED가 정말 멈춘 것인지(처리권 만료)는 lease_until을 DB 시각과 비교해야
    // 해서, 실제 처리권 획득·상태 변경 쿼리(InboxEventRepository.tryAcquireForRetry, InboxEventJpaRepository.ignoreIfStopped)가 판단한다.
    public void assertRetryable() {
        if (isSettlementTransfer()) {
            throw new UnsupportedInboxEventRetryException(SETTLEMENT_TRANSFER_GUIDE + " id=" + this.id);
        }
        if (!isStoppable()) {
            throw new UnsupportedInboxEventRetryException(
                    "FAILED 또는 처리가 멈춘 RECEIVED 이벤트만 재실행할 수 있습니다. id=" + this.id + ", status=" + this.status);
        }
    }

    public void assertIgnorable() {
        if (isSettlementTransfer()) {
            throw new InvalidInboxEventStatusTransitionException(SETTLEMENT_TRANSFER_GUIDE + " id=" + id);
        }
        if (!isStoppable()) {
            throw new InvalidInboxEventStatusTransitionException(
                    "FAILED 또는 처리가 멈춘 RECEIVED 이벤트만 확인 처리할 수 있습니다. id=" + id + ", status=" + status);
        }
    }

    // 지급요청 inbox는 조회만 열어 둔다. 재실행하면 같은 요청을 다시 보내게 되고, 확인 처리하면 정산 상태와 어긋난다 — 정산
    // 관리 API(재시도·결과 정정)가 정산과 inbox를 함께 바꾼다.
    private static final String SETTLEMENT_TRANSFER_GUIDE =
            "지급요청 이벤트는 여기서 처리할 수 없습니다. 정산 관리의 재시도·결과 정정 API를 사용하세요.";

    private boolean isSettlementTransfer() {
        return eventType == OutboxEventType.SETTLEMENT_TRANSFER;
    }

    private boolean isStoppable() {
        return status == InboxEventStatus.FAILED || status == InboxEventStatus.RECEIVED;
    }
}
