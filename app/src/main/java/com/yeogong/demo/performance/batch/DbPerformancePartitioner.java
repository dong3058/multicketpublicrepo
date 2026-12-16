package com.yeogong.demo.performance.batch;

import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RequiredArgsConstructor
@Slf4j
public class DbPerformancePartitioner implements Partitioner {

    private final AdvancePerformanceRepository advancePerformanceRepository;
    private final int gridSize;
    private final LocalDateTime schedulerRunAt;

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {

        List<Long> ids=advancePerformanceRepository.getMaxMinId(schedulerRunAt);

        Long maxId = ids.getFirst();
        Long minId = ids.getLast();

        Map<String, ExecutionContext> partitions = new HashMap<>();

        if (maxId == null || minId == null) {
            log.info("DbPerformancePartitioner: schedulerRunAt={} 이후 동기화된 공연 없음", schedulerRunAt);
            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("offset", 0L);
            ctx.putLong("limit", 0L);
            partitions.put("detailPartition1", ctx);
            return partitions;
        }

        long total = maxId - minId + 1;
        long limit = (long) Math.ceil((double) total / this.gridSize);

        for (int i = 0; i < this.gridSize; i++) {
            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("offset", minId + (long) i * limit);
            ctx.putLong("limit", limit);

            log.info("limit:{}  offest:{}",limit,minId + (long) i * limit);
            partitions.put("detailPartition" + (i + 1), ctx);
        }
        return partitions;
    }
}
