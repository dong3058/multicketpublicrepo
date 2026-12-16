package com.yeogong.demo.settlement.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.performance.dto.PerformanceCreatorId;
import com.yeogong.demo.settlement.SettlementDateCalculator;
import com.yeogong.demo.settlement.SettlementMemo;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.settlement.dto.SettlementOrderAggDto;
import com.yeogong.demo.ticket.port.TicketDatePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 지난 회차를 정산한다 — 회차들의 주문을 집계해 창작자 id를 매핑하고 벌크 INSERT한 뒤, 회차를 정산 완료로 표시한다.
 * {@code com.yeogong.demo.settlement.batch.SettlementChunkWriter}가 파티션 Worker Step의 청크(회차 여러 건)마다 호출한다.
 *
 * <p>주문 집계와 창작자 id 조회는 청크의 회차·공연 전체를 IN 한 번으로 묶어 회차마다 반복 조회하지 않는다. 실제 저장도
 * 회차마다 Hibernate로 한 건씩 save하는 대신 {@code SettlementJdbcRepository#bulkInsert}로 청크 전체를
 * 한 번의 다중 VALUES INSERT로 적재한다.</p>
 *
 * <p>정산 row 생성은 PG 전송을 자동으로 트리거하지 않는다 — 관리자가 정산 상세 화면에서 건별로
 * 수동 트리거({@code SettlementAdminService.requestPgTransfer} → {@code SettlementTransferService.transfer}를
 * 동기 직접 호출)해야 한다(docs/SETTLEMENT_FLOW.md 참고). 정산 시스템이 실제로 운영에 쓰인 적이
 * 없어 과거 발행된 이벤트가 존재하지 않으므로, 한때 있었던 PG 전송용 outbox 이벤트 타입
 * ({@code OutboxEventType.SETTLEMENT_TRANSFER})과 그 DLQ 재시도 경로는 코드에서 완전히 제거했다.</p>
 *
 * <p>이 서비스와 {@code SettlementJdbcRepository#bulkInsert} 모두 자체 트랜잭션을 걸지 않는다 — 유일한
 * 호출 경로가 정산 배치 Writer({@code SettlementChunkWriter})라 Spring Batch 청크 트랜잭션 하나가 경계를
 * 관리한다. 예전엔 메서드 전체가 {@code REQUIRES_NEW}여서 공휴일 API({@link SettlementDateCalculator}, 월 첫
 * 호출 시 조회 후 메모리 캐싱)를 기다리는 동안 청크 커넥션에 더해 새 커넥션을 하나 더 붙잡았고, 정산 row를
 * 청크와 별개로 먼저 커밋해 버려 청크 롤백 후 재처리 시 유니크 제약과 충돌할 여지도 있었다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SettlementCreationService {

    private final PerformancePort performancePort;
    private final SettlementPort settlementPort;
    private final OrderPort orderPort;
    private final TicketDatePort ticketDatePort;
    private final SettlementDateCalculator settlementDateCalculator;

    /**
     * 정산 수수료율(%) — 총 판매금액에 곱해 정산 당시 수수료를 계산한다(기본 6.5). 플랫폼·PG 수수료를
     * 나누지 않은 단일 비율이며, 정산 row 생성 시점의 값이 {@code SettlementMemo.feeRate}로 스냅샷된다.
     */
    @Value("${settlement.fee-rate:6.5}")
    private BigDecimal feeRate;

    /**
     * 회차들의 정산 row를 만들고 회차를 정산 완료로 표시한다. 판매가 없는 회차도 표시해야 다음 배치가 다시 고르지
     * 않는다. 정산 row 생성과 완료 표시가 같은 청크 트랜잭션이라 둘 중 하나만 남는 일이 없다.
     *
     * @return 만든 정산 row 수
     */
    public int settleRounds(List<Long> ticketDateIds, LocalDateTime settledAt) {
        if (ticketDateIds.isEmpty()) {
            return 0;
        }
        List<SettlementOrderAggDto> candidates = orderPort.getSettlementCandidatesForTicketDates(ticketDateIds);
        int created = createSettlementsForCandidates(candidates).size();
        ticketDatePort.markSettled(ticketDateIds, settledAt);
        return created;
    }

    public List<Long> createSettlementsForCandidates(List<SettlementOrderAggDto> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<Long> performanceIds = candidates.stream()
                .map(SettlementOrderAggDto::getPerformanceId)
                .distinct()
                .toList();
        Map<Long, Long> creatorIdByPerformanceId = performancePort.findCreatorIdsByIdIn(performanceIds).stream()
                .collect(Collectors.toMap(PerformanceCreatorId::performanceId, PerformanceCreatorId::creatorId));

        // 정산 예정일 = 회차일 + 영업일 7일. 회차 단위로 정산하므로 회차마다 자기 날짜를 기준으로 삼는다 — 공연·시즌
        // 종료일을 기준으로 하면 오픈런처럼 시즌이 긴 공연은 이미 끝난 회차의 지급이 시즌 끝까지 밀린다.
        // 같은 날 회차가 여러 개여도 영업일 계산은 한 번만 한다.
        Map<LocalDate, LocalDate> settlementDateByRoundDate = new HashMap<>();
        List<SettlementBulkInsertRow> rows = new ArrayList<>();
        for (SettlementOrderAggDto candidate : candidates) {
            Long creatorId = creatorIdByPerformanceId.get(candidate.getPerformanceId());
            if (creatorId == null) {
                log.error("[SettlementBatch] 존재하지 않는 공연이라 정산 생성 건너뜀 — performanceId={}, ticketDateId={}",
                        candidate.getPerformanceId(), candidate.getTicketDateId());
                continue;
            }
            LocalDate settlementDate = settlementDateByRoundDate.computeIfAbsent(
                    candidate.getEnableDate().toLocalDate(), settlementDateCalculator::calculateSettlementDate);
            rows.add(toInsertRow(candidate, creatorId, settlementDate));
        }
        if (rows.isEmpty()) {
            return List.of();
        }
        return settlementPort.bulkInsert(rows);
    }

    private SettlementBulkInsertRow toInsertRow(SettlementOrderAggDto candidate, Long creatorId, LocalDate settlementDate) {
        long totalSuccessAmount = candidate.getPaidAmount() != null ? candidate.getPaidAmount() : 0L;
        long totalCancelAmount = candidate.getCancelAmount() != null ? candidate.getCancelAmount() : 0L;
        // 정산 금액 = 총 판매금액 - 수수료(총 판매금액 × 정산 당시 수수료율).
        SettlementMemo memo = SettlementMemo.calculate(totalSuccessAmount, totalCancelAmount, feeRate);

        return new SettlementBulkInsertRow(
                candidate.getPerformanceId(),
                candidate.getTicketDateId(),
                candidate.getEnableDate(),
                creatorId,
                memo.getFinalAmount(),
                settlementDate,
                memo.getTotalSuccessAmount(),
                memo.getTotalCancelAmount(),
                memo.getFeeRate(),
                memo.getFinalAmount());
    }
}
