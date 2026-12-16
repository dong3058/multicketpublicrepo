package com.yeogong.demo.settlement.port;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.CreatorSettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
import com.yeogong.demo.settlement.dto.SettlementListRequest;
import com.yeogong.demo.settlement.dto.SettlementListResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** settlement 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.settlement.adapter.SettlementPersistenceAdapter}가 맡는다. */
public interface SettlementPort {

    Optional<Settlement> findById(Long id);

    Optional<Settlement> findByIdForTransfer(Long id);

    SettlementListResponse getList(SettlementListRequest request);

    CreatorSettlementListResponse getListForCreator(Long creatorId, Long cursorId, SettlementStatus status, Long performanceId);

    SettlementItemDto getSettlementForRound(Long performanceId, Long ticketDateId);

    List<Long> bulkInsert(List<SettlementBulkInsertRow> rows);



    /** 지급요청 상태 전이 — 기대 상태일 때만 바꾸는 조건부 UPDATE, 바뀐 row 수를 돌려준다(0이면 다른 쪽이 먼저 바꿈). */
    int startTransfer(Long id, SettlementStatus from, int attempt, int nextAttempt, String requestId, UUID eventId,
                      LocalDate payDate);

    int markRequested(Long id, String requestId);

    int markTransferFailed(Long id, String requestId, String reason);

    int overrideTransferResult(Long id, SettlementStatus from, SettlementStatus to, String reason);
}
