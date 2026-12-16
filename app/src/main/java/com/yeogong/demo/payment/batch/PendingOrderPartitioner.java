package com.yeogong.demo.payment.batch;

import com.yeogong.demo.payment.dto.OrderBatchIds;
import com.yeogong.demo.payment.repository.OrderAdvanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * PENDING 주문의 {@code orderId}(Long) MIN/MAX 범위를 {@code gridSize}개 파티션으로 균등 분할한다.
 *
 * <p>각 파티션 ExecutionContext에 다음 키를 설정한다.
 * <ul>
 *   <li>{@code partitionMinId} — 담당 구간 시작 orderId (inclusive)</li>
 *   <li>{@code partitionMaxId} — 담당 구간 끝   orderId (inclusive)</li>
 * </ul>
 *
 * <p>대상 주문이 없으면 모든 파티션에 빈 구간({@code minId=1, maxId=0})을 설정하여
 * Worker Step이 0건으로 즉시 종료되도록 한다.</p>
 *
 * <p>QueryDSL 기반의 {@link OrderAdvanceRepository}를 사용하므로 JDBC 의존 없음.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class PendingOrderPartitioner implements Partitioner {

    private final OrderAdvanceRepository orderAdvanceRepository;
    private final int gridSize;
    /** 배치 실행 시각 − 1시간(CUTOFF_MINUTES, {@code PendingOrderBatchConfig} 참고) — 이 시각보다 이전에 생성된 PENDING 주문이 처리 대상 */
    private final LocalDateTime cutoff;

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {

        /* ── 1. QueryDSL로 처리 대상 orderId MIN/MAX 조회 ─────────────────── */
        OrderBatchIds ids = orderAdvanceRepository.getMinMax(cutoff);
        Long minId = ids.getMinId();
        Long maxId = ids.getMaxId();

        Map<String, ExecutionContext> partitions = new HashMap<>();

        /* ── 2. 대상이 없으면 빈 파티션 반환 ──────────────────────────────── */
        if (minId == null || maxId == null) {
            log.info("[PendingOrderBatch] 처리 대상 PENDING 주문 없음 — 빈 파티션 생성, cutoff={}", cutoff);
            for (int i = 0; i < this.gridSize; i++) {
                ExecutionContext ctx = new ExecutionContext();
                ctx.putLong("partitionMinId", 1L);
                ctx.putLong("partitionMaxId", 0L); // min > max → WHERE 조건이 항상 거짓
                partitions.put("orderPartition" + i, ctx);
            }
            return partitions;
        }

        /* ── 3. [minId, maxId] 구간을 gridSize 등분 ───────────────────────── */
        long total     = maxId - minId + 1;
        long chunkSize = Math.max(1L, (long) Math.ceil((double) total / this.gridSize));

        for (int i = 0; i < this.gridSize; i++) {
            long start = minId + (long) i * chunkSize;
            long end   = (i == this.gridSize - 1)
                    ? maxId
                    : Math.min(start + chunkSize - 1, maxId);

            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("partitionMinId", start);
            ctx.putLong("partitionMaxId", end);

            log.info("[PendingOrderBatch] 파티션[{}] → orderId [{}, {}]", i, start, end);
            partitions.put("orderPartition" + i, ctx);
        }

        return partitions;
    }
}
