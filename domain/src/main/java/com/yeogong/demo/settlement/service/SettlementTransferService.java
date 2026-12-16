package com.yeogong.demo.settlement.service;

import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.PayoutOutcome;
import com.yeogong.demo.settlement.dto.PayoutRequest;
import com.yeogong.demo.settlement.exception.SettlementTransferRejectedException;
import com.yeogong.demo.settlement.port.PlatformTransferClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Optional;

/**
 * 정산 지급요청을 두 단계로 나눠 처리한다.
 * <ol>
 *   <li>{@link #requestTransfer}·{@link #retryTransfer} — 관리자 지급요청·재시도: PROCESSING 전이 + outbox 적재(같은 트랜잭션)</li>
 *   <li>{@link #processTransfer} — outbox 메시지 소비: 이니시스 지급요청 후 결과에 따라 상태 변경</li>
 * </ol>
 * 이니시스 송금결과 조회는 건별이 아니라 기간 단위로만 돼 자동으로 확정하지 않는다 — REQUESTED("이니시스가 지급요청을
 * 접수함")가 자동으로 추적하는 마지막 상태이고, 어긋난 건은 관리자가 결과를 정정한다({@link SettlementTransferResultService#overrideTransferResult}).
 *
 * <p>지급요청은 실패하면 다시 보내지 않는다 — 통신 오류는 이니시스에 접수됐는지 알 수 없어, 같은 요청을 자동으로 다시 보내면
 * 이중 지급 위험이 있다. 실패는 재시도 없이 DLQ로 가고, DLQ 소비가 정산을 FAILED(이니시스 확인요망)로 남긴다. 관리자는
 * 이니시스에서 확인한 뒤 새 X-Request-ID로 재시도하거나 결과를 정정한다.</p>
 *
 * <p>중복 처리는 락 없이 상태 전이 UPDATE의 조건("이 상태·이 X-Request-ID일 때만")으로 막는다 — 동시에 들어온 쪽 중
 * 하나만 바뀌고, 나머지는 바뀐 row 수 0을 보고 물러난다. 이 클래스는 트랜잭션을 걸지 않는다 — 이니시스 HTTP는 DB
 * 커넥션 없이 보내고, 그 앞뒤 상태 변경만 {@link SettlementTransferResultService}의 짧은 트랜잭션으로 커밋한다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SettlementTransferService {

    private final PlatformTransferClient platformTransferClient;
    private final SettlementTransferResultService settlementTransferResultService;

    /** 관리자 지급요청. PENDING이 아니거나 동시 요청에서 진 쪽은 400으로 거절된다. */
    public void requestTransfer(Long settlementId) {
        settlementTransferResultService.startTransfer(settlementId, LocalDate.now());
    }

    /** 관리자 재시도. FAILED가 아니거나 동시 요청에서 진 쪽은 400으로 거절된다. 새 X-Request-ID로 한 번 시도한다. */
    public void retryTransfer(Long settlementId) {
        settlementTransferResultService.retryTransfer(settlementId, LocalDate.now());
    }

    /**
     * outbox 메시지 소비 — 이니시스 지급요청 후 결과에 따라 상태를 바꾼다.
     * <ul>
     *   <li>접수(SB01·SB05) → REQUESTED</li>
     *   <li>중복 접수(EH06) → REQUESTED — 같은 X-Request-ID가 이미 접수돼 있다는 뜻이라 접수로 본다</li>
     *   <li>거절(그 외 code) → 예외. 호출부가 재시도 없이 DLQ로 보내 FAILED가 된다</li>
     *   <li>통신 오류 → 예외 그대로. 마찬가지로 재시도 없이 DLQ → FAILED(이니시스 확인요망)</li>
     * </ul>
     * 정산이 이 메시지의 X-Request-ID로 PROCESSING이 아니면 아무것도 하지 않는다 — 재전달·관리자 정정 뒤 늦게 온 메시지에도 안전하다.
     */
    public void processTransfer(Long settlementId, String requestId) {
        Optional<PayoutRequest> request = settlementTransferResultService.loadPayoutRequest(settlementId, requestId);
        if (request.isEmpty()) {
            log.info("[SettlementTransfer] 처리 대상 아님(이미 처리됐거나 이전 차수 메시지) — 스킵. settlementId={}, requestId={}",
                    settlementId, requestId);
            return;
        }

        PayoutOutcome outcome = platformTransferClient.requestPayout(request.get());
        switch (outcome.type()) {
            case ACCEPTED, DUPLICATE -> settlementTransferResultService.markRequested(settlementId, requestId);
            case REJECTED -> throw new SettlementTransferRejectedException(
                    "지급요청 거절: code=" + outcome.code() + ", msg=" + outcome.message());
        }
    }

    /** 관리자 결과 정정 — 정산과 같은 시도의 지급요청 inbox를 함께 바꾼다. */
    public void overrideTransferResult(Long settlementId, SettlementStatus target, String reason) {
        settlementTransferResultService.overrideTransferResult(settlementId, target, reason);
    }

    /** DLQ 소비 전용 — 이 X-Request-ID로 아직 PROCESSING인 정산을 FAILED(이니시스 확인요망)로 바꾼다. */
    public void markNeedsInicisCheck(Long settlementId, String requestId, String reason) {
        settlementTransferResultService.markTransferFailed(settlementId, requestId, reason);
    }
}
