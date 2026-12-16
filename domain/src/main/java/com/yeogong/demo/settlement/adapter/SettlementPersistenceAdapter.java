package com.yeogong.demo.settlement.adapter;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.CreatorSettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
import com.yeogong.demo.settlement.dto.SettlementListRequest;
import com.yeogong.demo.settlement.dto.SettlementListResponse;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.settlement.repository.SettlementAdminRepository;
import com.yeogong.demo.settlement.repository.SettlementAdvanceRepository;
import com.yeogong.demo.settlement.repository.SettlementJdbcRepository;
import com.yeogong.demo.settlement.repository.SettlementRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link SettlementPort}의 JPA/QueryDSL 구현 — {@link SettlementRepository}, {@link SettlementAdminRepository}, {@link SettlementAdvanceRepository}, {@link SettlementJdbcRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class SettlementPersistenceAdapter implements SettlementPort {

    private final SettlementRepository settlementRepository;
    private final SettlementAdminRepository settlementAdminRepository;
    private final SettlementAdvanceRepository settlementAdvanceRepository;
    private final SettlementJdbcRepository settlementJdbcRepository;

    @Override
    public Optional<Settlement> findById(Long id) {
        return settlementRepository.findById(id);
    }

    @Override
    public Optional<Settlement> findByIdForTransfer(Long id) {
        return settlementRepository.findByIdForTransfer(id);
    }

    @Override
    public SettlementListResponse getList(SettlementListRequest request) {
        return settlementAdminRepository.getList(request);
    }

    @Override
    public CreatorSettlementListResponse getListForCreator(Long creatorId, Long cursorId, SettlementStatus status, Long performanceId) {
        return settlementAdvanceRepository.getListForCreator(creatorId, cursorId, status, performanceId);
    }

    @Override
    public SettlementItemDto getSettlementForRound(Long performanceId, Long ticketDateId) {
        return settlementAdvanceRepository.getSettlementForRound(performanceId, ticketDateId);
    }

    @Override
    public List<Long> bulkInsert(List<SettlementBulkInsertRow> rows) {
        return settlementJdbcRepository.bulkInsert(rows);
    }



    @Override
    public int startTransfer(Long id, SettlementStatus from, int attempt, int nextAttempt, String requestId,
                             UUID eventId, LocalDate payDate) {
        return settlementRepository.startTransfer(id, from, attempt, nextAttempt, requestId, eventId, payDate);
    }

    @Override
    public int markRequested(Long id, String requestId) {
        return settlementRepository.markRequested(id, requestId);
    }


    @Override
    public int markTransferFailed(Long id, String requestId, String reason) {
        return settlementRepository.markTransferFailed(id, requestId, reason);
    }

    @Override
    public int overrideTransferResult(Long id, SettlementStatus from, SettlementStatus to, String reason) {
        return settlementRepository.overrideTransferResult(id, from, to, reason);
    }
}
