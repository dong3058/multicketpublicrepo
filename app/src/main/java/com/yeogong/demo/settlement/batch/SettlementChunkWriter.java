package com.yeogong.demo.settlement.batch;

import com.yeogong.demo.settlement.service.SettlementCreationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 정산 배치 Worker Step의 Writer — 청크(최대 {@code CHUNK_SIZE}개 회차)의 회차 id를 {@link SettlementCreationService}에
 * 넘겨 정산 row를 벌크 INSERT하고 회차를 정산 완료(settled_at)로 표시한다.
 *
 * <p>정산 row 생성까지만 자동이고, 실제 PG(이니시스) 지급요청은 이 Writer가(또는
 * {@link SettlementCreationService}가) 트리거하지 않는다 — 관리자가 정산 상세 화면의
 * "PG사로 정산요청" 버튼({@code SettlementAdminService.requestPgTransfer})으로 건별로 수동 트리거해야
 * 한다(요구사항 변경 — 자동 지급요청을 의도적으로 껐다). 정산 시스템이 실제로 운영에 쓰인 적이 없어
 * 과거 발행된 이벤트가 존재하지 않으므로, 한때 있었던 자동 발행 경로({@code SettlementTransferEvent},
 * outbox {@code OutboxEventType.SETTLEMENT_TRANSFER})와 그 MQ 소비 분기는 코드에서 완전히
 * 제거했다 — 관리자 수동 트리거만 {@code SettlementTransferService.transfer}를 직접 호출한다.</p>
 *
 * <p>정산 row INSERT({@link com.yeogong.demo.settlement.repository.SettlementJdbcRepository#bulkInsert})는 별도
 * 트랜잭션 없이 이 Writer의 청크 트랜잭션에 합류한다 — 청크가 롤백되면 정산 row도 함께 롤백되고, 다음
 * 재처리/다음날 배치가 다시 만든다(정산 완료 표시도 같은 트랜잭션이라 함께 롤백된다).</p>
 */
@Slf4j
@RequiredArgsConstructor
public class SettlementChunkWriter implements ItemWriter<Long> {

    private final SettlementCreationService settlementCreationService;
    private final LocalDateTime referenceDateTime;

    @Override
    public void write(Chunk<? extends Long> chunk) throws Exception {
        List<Long> ticketDateIds = List.copyOf(chunk.getItems());
        int created = settlementCreationService.settleRounds(ticketDateIds, referenceDateTime);

        log.info("[SettlementBatch] 청크 정산 생성 완료 — 회차 {}건, 정산 {}건 (지급요청은 관리자 수동 트리거 대기)",
                ticketDateIds.size(), created);
    }
}
