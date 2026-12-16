package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.data.domain.PageRequest;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 상세 미수집 회차를 id 구간으로 나눈다. 한 번 실행에 상세 API를 부를 회차는 오래된 순으로 {@code maxTargets}건까지만
 * 잡는다 — dev·prod가 같은 키의 하루 호출 한도를 나눠 쓰므로, 첫 수집처럼 신규 회차가 한꺼번에 많아도 하루 예산을 넘지
 * 않게 하고 남은 회차는 다음 실행에 넘긴다.
 */
@Slf4j
@RequiredArgsConstructor
public class OverseaDbPartitioner implements Partitioner {

    private final OverseaPerformanceRepository repository;
    private final int gridSize;
    private final int maxTargets;

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {
        List<Long> targetIds = repository.findIdsByDetailNotSynced(PageRequest.of(0, maxTargets));

        Map<String, ExecutionContext> partitions = new HashMap<>();

        if (targetIds.isEmpty()) {
            log.info("OverseaDbPartitioner: 상세 미수집 데이터 없음");
            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("offset", 0L);
            ctx.putLong("limit", 0L);
            partitions.put("overseaDetailPartition1", ctx);
            return partitions;
        }

        long minId = targetIds.get(0);
        long maxId = targetIds.get(targetIds.size() - 1);
        long total = maxId - minId + 1;
        long limit = (long) Math.ceil((double) total / this.gridSize);
        log.info("OverseaDbPartitioner: 상세 미수집 {}건(상한 {}) — id {}~{}", targetIds.size(), maxTargets, minId, maxId);

        for (int i = 0; i < this.gridSize; i++) {
            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("offset", minId + (long) i * limit);
            ctx.putLong("limit", limit);
            log.info("overseaDetailPartition{}: offset={}, limit={}", i + 1, minId + (long) i * limit, limit);
            partitions.put("overseaDetailPartition" + (i + 1), ctx);
        }
        return partitions;
    }
}
