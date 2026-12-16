package com.yeogong.demo.outbox.batch;

import com.yeogong.demo.outbox.repository.InboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 처리 도중 멈춘 inbox 이벤트(RECEIVED, 처리권 만료)의 id MIN/MAX 범위를 {@code gridSize}개 파티션으로 균등 분할한다.
 * 각 파티션 ExecutionContext에 {@code partitionMinId}·{@code partitionMaxId}(둘 다 포함)를 넣는다.
 *
 * <p>대상이 없으면 모든 파티션에 빈 구간({@code minId=1, maxId=0})을 넣어 Worker Step이 0건으로 바로 끝나게 한다.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class StalledInboxEventPartitioner implements Partitioner {

    private final InboxEventRepository inboxEventRepository;
    private final int gridSize;
    /** 배치 시작 시각 — 처리권(lease_until)이 이 시각보다 앞서 만료된 RECEIVED가 대상 */
    private final LocalDateTime cutoff;

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {
        InboxEventRepository.IdRange range = inboxEventRepository.findStalledReceivedIdRange(cutoff);
        Map<String, ExecutionContext> partitions = new HashMap<>();

        if (range.minId() == null || range.maxId() == null) {
            log.info("[StalledInboxBatch] 처리 대상 없음 — 빈 파티션 생성, cutoff={}", cutoff);
            for (int i = 0; i < this.gridSize; i++) {
                partitions.put("inboxPartition" + i, range(1L, 0L));
            }
            return partitions;
        }

        long minId = range.minId();
        long maxId = range.maxId();
        long chunk = Math.max(1L, (long) Math.ceil((double) (maxId - minId + 1) / this.gridSize));
        for (int i = 0; i < this.gridSize; i++) {
            long start = minId + (long) i * chunk;
            long end = (i == this.gridSize - 1) ? maxId : Math.min(start + chunk - 1, maxId);
            log.info("[StalledInboxBatch] 파티션[{}] → id [{}, {}]", i, start, end);
            partitions.put("inboxPartition" + i, range(start, end));
        }
        return partitions;
    }

    private ExecutionContext range(long start, long end) {
        ExecutionContext ctx = new ExecutionContext();
        ctx.putLong("partitionMinId", start);
        ctx.putLong("partitionMaxId", end);
        return ctx;
    }
}
