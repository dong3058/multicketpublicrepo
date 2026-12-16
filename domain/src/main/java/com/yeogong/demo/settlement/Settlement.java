package com.yeogong.demo.settlement;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Entity
@Getter
@NoArgsConstructor
@Table(uniqueConstraints = @UniqueConstraint(name = "uq_settlement_performance_ticket_date",
        columnNames = {"performance_id", "ticket_date_id"}))
public class Settlement extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id", nullable = false)
    private Performance performance;

    /**
     * 정산 대상 회차 id — 정산 row는 회차마다 하나다((performance_id, ticket_date_id) 유니크). 같은 공연에 같은 일시
     * 회차가 여럿일 수 있어 회차 일시로는 회차를 가리지 못한다. TicketDate 연관관계 없이 id 값만 둔다.
     */
    @Column(name = "ticket_date_id", nullable = false)
    private Long ticketDateId;

    /** 정산 대상 회차 일시 — 표시용으로 생성 시점의 TicketDate.enableDate 값을 스냅샷으로 남긴다. */
    @Column(nullable = false)
    private LocalDateTime enableDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member creator;

    @Column(nullable = false)
    private Long settlementAmount;

    @Column(nullable = false)
    private LocalDate settlementDate;

    @Embedded
    private SettlementMemo memo;

    /**
     * 이번 시도에서 이니시스 지급요청에 싣는 X-Request-ID — 관리자가 지급요청할 때({@code SettlementRepository.startTransfer})
     * 채워진다. 이니시스 지급요청 응답에는 이체 건 고유 ID가 없어 이 값을 감사·추적용 참조값으로 저장한다.
     * 값은 시도(첫 요청·관리자 재시도)마다 {@code IniRequestId}가 이니시스 형식(UUID-KST 타임스탬프)으로 새로 만든다 — 같은 ID로
     * 다시 보내면 이니시스가 중복 접수(EH06)로 막아 재지급이 나가지 않는다. 실패해도 지우지 않아, 관리자가 이니시스 송금결과와
     * 대조할 때 어느 요청이었는지 알 수 있다. 컬럼명은 과거 PortOne 시절의 transfer_id를 그대로 쓴다.
     */
    private String transferId;

    /** 이번 시도의 지급요청 outbox 이벤트 id — 관리자가 결과를 정정할 때 같은 시도의 inbox 행을 찾아 함께 바꾼다. */
    private UUID transferEventId;

    /** 지급요청 시도 차수 — 첫 요청은 그대로, 실패 뒤 관리자 재시도마다 1 늘어난다. */
    @ColumnDefault("0")
    @Column(nullable = false)
    private int transferAttempt;

    /** 이번 시도에서 이니시스에 보낸 지급일자(dtPay). */
    private LocalDate payDate;

    /** 가장 최근 실패 사유(이니시스 거절·통신 오류·관리자 정정 사유) — 관리자 화면 표시용. */
    @Column(length = 500)
    private String lastTransferError;

    /** 정산 처리 상태 — 허용 전이는 {@link SettlementStatus} 참고. row 생성 시점엔 항상 PENDING이다. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SettlementStatus status = SettlementStatus.PENDING;

    /**
     * 낙관적 락(soft lock) 버전 — 지급요청 결과 반영({@code SettlementTransferResultService})은 트랜잭션
     * 밖에서 PG를 호출한 뒤 짧은 트랜잭션으로 상태를 바꾸므로, 같은 정산에 대한 동시 요청(관리자 더블클릭
     * 등)이 서로의 상태 전이를 덮어쓰지 않도록 커밋 시점에 버전 충돌을 감지한다. 정산 row는
     * {@code SettlementJdbcRepository}가 JDBC로 벌크 생성하므로 DB 기본값 0을 함께 둔다.
     */
    @Version
    @ColumnDefault("0")
    @Column(nullable = false)
    private Long version;

    public Settlement(Performance performance, Long ticketDateId, LocalDateTime enableDate, Member creator,
                       Long settlementAmount, LocalDate settlementDate, SettlementMemo memo) {
        this.performance = performance;
        this.ticketDateId = ticketDateId;
        this.enableDate = enableDate;
        this.creator = creator;
        this.settlementAmount = settlementAmount;
        this.settlementDate = settlementDate;
        this.memo = memo;
    }

    private static final int ERROR_MESSAGE_MAX_LENGTH = 500;

    // 지급요청 상태 전이(PENDING·FAILED → PROCESSING → REQUESTED 또는 FAILED, 관리자 정정)는 엔티티를 고쳐
    // 커밋하지 않고 {@code SettlementRepository}의 조건부 UPDATE로 한다 — 상태 확인과 변경을 한 문장으로 묶어 여러
    // 서버·컨슈머가 동시에 들어와도 한 쪽만 성공하게 하기 위해서다. 여기에는 그 전이에 쓰는 값 계산과 읽기 전용
    // 판정만 둔다.

    /**
     * 관리자 지급요청 전 가드 — PENDING이 아니면 상태별 안내 문구로 거절한다. 동시 요청은 이 검사를 함께 통과할 수
     * 있으므로, 실제 배타 보장은 조건부 UPDATE({@code SettlementRepository.startTransfer})가 한다.
     */
    public void assertTransferRequestable() {
        switch (status) {
            case REQUESTED -> throw new SettlementValidationException(
                    "이미 이니시스에 지급요청이 접수된 정산입니다. id=" + id);
            case PROCESSING -> throw new SettlementValidationException("지급요청을 처리 중인 정산입니다. id=" + id);
            case FAILED -> throw new SettlementValidationException(
                    "지급요청이 실패한 정산입니다. 이니시스 송금결과를 확인한 뒤 재시도하세요. id=" + id);
            case PENDING -> { }
        }
    }

    /**
     * 관리자 재시도 전 가드 — FAILED만 재시도할 수 있다. 실패한 요청이 이니시스에 실제로 접수됐는지는 관리자가 이니시스
     * 송금결과로 먼저 확인해야 한다(새 X-Request-ID로 나가 이니시스가 중복으로 막아 주지 않는다).
     */
    public void assertTransferRetryable() {
        if (status != SettlementStatus.FAILED) {
            throw new SettlementValidationException("지급요청이 실패한 정산만 재시도할 수 있습니다. id=" + id + ", status=" + status);
        }
    }

    /** 이번에 시작할 시도의 차수 — 실패 뒤 재시도면 1 늘린다. */
    public int nextTransferAttempt() {
        return status == SettlementStatus.FAILED ? transferAttempt + 1 : transferAttempt;
    }

    /**
     * 관리자 결과 정정 가드 — 이니시스 송금결과와 대조해 성공(REQUESTED)·실패(FAILED)로만 바꿀 수 있다. 지급요청을 한 번도 하지
     * 않은 PENDING은 대상이 아니고, 이미 같은 상태면 바꿀 것이 없다.
     */
    public void assertResultOverridable(SettlementStatus target) {
        if (target != SettlementStatus.REQUESTED && target != SettlementStatus.FAILED) {
            throw new SettlementValidationException("REQUESTED 또는 FAILED로만 정정할 수 있습니다. target=" + target);
        }
        if (status == SettlementStatus.PENDING) {
            throw new SettlementValidationException("지급요청 전인 정산은 결과를 정정할 수 없습니다. id=" + id);
        }
        if (status == target) {
            throw new SettlementValidationException("이미 " + target + " 상태인 정산입니다. id=" + id);
        }
    }

    /** 이번 시도의 지급요청 outbox 이벤트 id — 이 컬럼이 생기기 전에 시작한 지급요청이면 비어 있다. */
    public Optional<UUID> findTransferEventId() {
        return Optional.ofNullable(transferEventId);
    }

    /** 지금 처리 중인 지급요청이 이 X-Request-ID의 것인지 — 이전 차수에서 남은 메시지를 걸러낸다. */
    public boolean isProcessing(String requestId) {
        return status == SettlementStatus.PROCESSING && requestId.equals(transferId);
    }

    /** 초기화 사유를 컬럼 길이(500자)에 맞춰 자른다. */
    public static String truncateTransferError(String message) {
        if (message == null || message.length() <= ERROR_MESSAGE_MAX_LENGTH) {
            return message;
        }
        return message.substring(0, ERROR_MESSAGE_MAX_LENGTH);
    }

    public String getMemoDescription() {
        return memo.toDescription(performance.getTitle(), enableDate);
    }
}
