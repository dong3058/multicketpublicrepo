package com.yeogong.demo.kopisrest.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;

import java.util.HashMap;
import java.util.Map;

/**
 * [minId, maxId] ID 구간을 gridSize개 파티션으로 균등 분할하는 범용 Partitioner — order_id/
 * performance_id 등 대상 컬럼과 무관하게 재사용한다({@code PendingOrderPartitioner}와 동일한
 * 분할 로직).
 *
 * <p>대상이 없으면(minId/maxId가 null) 모든 파티션에 빈 구간(minId=1, maxId=0)을 설정해 Worker
 * Step이 0건으로 즉시 종료되도록 한다.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class KopisIdRangePartitioner implements Partitioner {

    private final String batchName;
    private final Long minId;
    private final Long maxId;

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {
        Map<String, ExecutionContext> partitions = new HashMap<>();

        if (minId == null || maxId == null) {
            log.info("[{}] 처리 대상 없음 — 빈 파티션 생성", batchName);
            for (int i = 0; i < gridSize; i++) {
                ExecutionContext ctx = new ExecutionContext();
                ctx.putLong("partitionMinId", 1L);
                ctx.putLong("partitionMaxId", 0L);
                partitions.put(batchName + i, ctx);
            }
            return partitions;
        }

        long total = maxId - minId + 1;
        long chunkSize = Math.max(1L, (long) Math.ceil((double) total / gridSize));

        for (int i = 0; i < gridSize; i++) {
            long start = minId + (long) i * chunkSize;
            long end = (i == gridSize - 1) ? maxId : Math.min(start + chunkSize - 1, maxId);

            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("partitionMinId", start);
            ctx.putLong("partitionMaxId", end);

            log.info("[{}] 파티션[{}] → id [{}, {}]", batchName, i, start, end);
            partitions.put(batchName + i, ctx);
        }

        return partitions;
    }
}
