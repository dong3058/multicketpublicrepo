package com.yeogong.demo.settlement.service;

import com.yeogong.demo.payment.IniRequestId;
import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.outbox.port.OutboxPort;
import com.yeogong.demo.settlement.SettlementDateCalculator;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.PayoutRequest;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.port.SettlementPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Optional;

/**
 * {@link SettlementTransferService}가 이니시스 호출 앞뒤로 쓰는 짧은 DB 트랜잭션 구간들.
 *
 * <p>상태 전이는 전부 {@link SettlementPort}의 조건부 UPDATE("이 상태·이 X-Request-ID일 때만 변경")로 한다. 확인과
 * 변경이 한 문장이라 관리자 동시 클릭·여러 서버·같은 메시지의 중복 소비가 겹쳐도 한 쪽만 성공하고, 나머지는 바뀐 row
 * 수 0으로 알 수 있다. 이니시스 HTTP 호출은 트랜잭션 밖에서 한다. 같은 빈 안에서 트랜잭션 메서드를 부르면 프록시를
 * 우회하므로 별도 빈으로 분리했다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SettlementTransferResultService {

    private final SettlementPort settlementPort;
    private final SettlementDateCalculator settlementDateCalculator;
    private final OutboxEventPublisher outboxEventPublisher;
    private final OutboxPort outboxPort;

    /**
     * 관리자 지급요청 — PENDING → PROCESSING 조건부 UPDATE와 지급요청 outbox 적재를 한 트랜잭션으로 커밋한다. 같은
     * 정산에 동시에 들어온 요청은 UPDATE 한 건만 성공하고, 나머지는 outbox를 적재하지 않고 400으로 거절된다.
     */
    @Transactional
    public void startTransfer(Long settlementId, LocalDate today) {
        Settlement settlement = find(settlementId);
        settlement.assertTransferRequestable();
        begin(settlement, today);
    }

    /** 관리자 재시도 — FAILED → PROCESSING, 차수+1. 시작 방식은 {@link #startTransfer}와 같다. */
    @Transactional
    public void retryTransfer(Long settlementId, LocalDate today) {
        Settlement settlement = find(settlementId);
        settlement.assertTransferRetryable();
        begin(settlement, today);
    }

    // X-Request-ID는 시도마다 이니시스 형식(UUID-KST 타임스탬프)으로 새로 만든다 — 같은 값으로 다시 보내면 이니시스가 중복
    // 접수(EH06)로 막는다. outbox 이벤트 id를 정산 행에 먼저 기록해 두어야, 나중에 관리자가 결과를 정정할 때 이 시도의 inbox를 찾는다.
    private void begin(Settlement settlement, LocalDate today) {
        Long settlementId = settlement.getId();
        String requestId = IniRequestId.generate();
        LocalDate payDate = settlementDateCalculator.resolvePayDate(settlement.getSettlementDate(), today);
        OutboxEvent event = outboxEventPublisher.prepare(OutboxEventType.SETTLEMENT_TRANSFER,
                new SettlementTransferEvent(settlementId, requestId));
        if (settlementPort.startTransfer(settlementId, settlement.getStatus(), settlement.getTransferAttempt(),
                settlement.nextTransferAttempt(), requestId, event.getEventId(), payDate) == 0) {
            throw new SettlementValidationException("다른 요청이 같은 정산의 지급요청을 먼저 처리했습니다. id=" + settlementId);
        }
        outboxEventPublisher.publish(event);
        log.info("[SettlementTransfer] 지급요청 접수(PROCESSING) — settlementId={}, requestId={}, payDate={}",
                settlementId, requestId, payDate);
    }

    /**
     * 메시지 소비 시점에 보낼 지급요청 값. 정산이 그 X-Request-ID로 PROCESSING이 아니면(이미 처리됐거나 이전 차수에서
     * 남은 메시지) 비어 있다 — 같은 메시지가 재전달돼도 이니시스를 다시 부르지 않는다.
     */
    @Transactional(readOnly = true)
    public Optional<PayoutRequest> loadPayoutRequest(Long settlementId, String requestId) {
        Settlement settlement = find(settlementId);
        if (!settlement.isProcessing(requestId)) {
            return Optional.empty();
        }
        return Optional.of(new PayoutRequest(
                settlement.getTransferId(),
                settlement.getCreator().getId().toString(),
                settlement.getPayDate(),
                settlement.getSettlementAmount()));
    }

    /** PROCESSING → REQUESTED. @return 바뀌었으면 true */
    @Transactional
    public boolean markRequested(Long settlementId, String requestId) {
        return logResult(settlementPort.markRequested(settlementId, requestId),
                "이니시스 지급요청 접수(REQUESTED)", settlementId, requestId);
    }

    /** PROCESSING → FAILED(이니시스 확인요망) — 지급요청 메시지가 DLQ에 도착했을 때. @return 바뀌었으면 true */
    @Transactional
    public boolean markTransferFailed(Long settlementId, String requestId, String reason) {
        return logResult(settlementPort.markTransferFailed(settlementId, requestId, Settlement.truncateTransferError(reason)),
                "지급요청 실패(FAILED, 이니시스 확인요망)", settlementId, requestId);
    }

    /**
     * 관리자 결과 정정 — 이니시스 송금결과와 대조해 정산을 REQUESTED 또는 FAILED로 바꾸고, 같은 시도의 지급요청 inbox도 함께
     * 맞춘다(성공 → DONE, 실패 → FAILED). 둘이 한 트랜잭션이라 함께 반영되거나 함께 빠진다. inbox 행이 아직 없거나 처리 중이면
     * 정산만 바뀐다 — 그 뒤 메시지 소비는 정산이 이미 PROCESSING이 아니라 이니시스를 부르지 않는다.
     */
    @Transactional
    public void overrideTransferResult(Long settlementId, SettlementStatus target, String reason) {
        Settlement settlement = find(settlementId);
        settlement.assertResultOverridable(target);
        String memo = Settlement.truncateTransferError("[관리자 정정 → " + target + "] " + reason);
        if (settlementPort.overrideTransferResult(settlementId, settlement.getStatus(), target, memo) == 0) {
            throw new SettlementValidationException("다른 요청이 같은 정산의 상태를 먼저 바꿨습니다. id=" + settlementId);
        }
        settlement.findTransferEventId().ifPresent(eventId -> {
            if (outboxPort.overrideInboxStatus(eventId, target.toInboxStatus(), memo) == 0) {
                log.warn("[SettlementTransfer] 결과 정정 — inbox 행이 없거나 처리 중이라 정산만 바꿈. settlementId={}, eventId={}",
                        settlementId, eventId);
            }
        });
        log.info("[SettlementTransfer] 관리자 결과 정정 — settlementId={}, {} → {}", settlementId, settlement.getStatus(), target);
    }

    private static boolean logResult(int updated, String action, Long settlementId, String requestId) {
        if (updated > 0) {
            log.info("[SettlementTransfer] {} — settlementId={}, requestId={}", action, settlementId, requestId);
            return true;
        }
        log.info("[SettlementTransfer] {} 스킵 — 다른 쪽이 먼저 상태를 바꿈. settlementId={}, requestId={}",
                action, settlementId, requestId);
        return false;
    }

    private Settlement find(Long settlementId) {
        return settlementPort.findByIdForTransfer(settlementId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 정산입니다. id=" + settlementId));
    }
}
