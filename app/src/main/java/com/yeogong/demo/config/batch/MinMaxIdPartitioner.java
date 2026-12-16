package com.yeogong.demo.config.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * id MIN/MAX를 조회해 gridSize개 파티션으로 균등 분할하는 범용 파티셔너(현재 정산 생성 배치가 쓴다).
 *
 * <p>각 파티션 ExecutionContext에 다음 키를 설정한다.
 * <ul>
 *   <li>{@code minId} — 담당 구간 시작 performanceId (inclusive)</li>
 *   <li>{@code maxId} — 담당 구간 끝   performanceId (inclusive)</li>
 * </ul>
 *
 * <p>대상이 없으면 빈 파티션(minId=1, maxId=0)을 반환해 Worker Step이 0건으로 즉시 종료한다.
 */
@Slf4j
@RequiredArgsConstructor
public class MinMaxIdPartitioner implements Partitioner {

    private final JdbcTemplate jdbcTemplate;
    private final int gridSize;
    /** MIN/MAX를 한 번에 조회하는 SQL (예: "SELECT MIN(performance_id), MAX(performance_id) FROM ...") */
    private final String minMaxSql;
    private final Object[] params;
    private final String partitionPrefix;

    @Override
    public Map<String, ExecutionContext> partition(int gridSize) {
        Long[] range = jdbcTemplate.queryForObject(
                minMaxSql,
                (rs, n) -> new Long[]{rs.getObject(1, Long.class), rs.getObject(2, Long.class)},
                params
        );

        Map<String, ExecutionContext> partitions = new HashMap<>();

        if (range == null || range[0] == null) {
            log.info("[MinMaxIdPartitioner] {} 처리 대상 없음 — 빈 파티션 생성", partitionPrefix);
            for (int i = 0; i < this.gridSize; i++) {
                ExecutionContext ctx = new ExecutionContext();
                ctx.putLong("minId", 1L);
                ctx.putLong("maxId", 0L); // min > max → WHERE 조건이 항상 거짓
                partitions.put(partitionPrefix + i, ctx);
            }
            return partitions;
        }

        long minId = range[0];
        long maxId = range[1];
        long total = maxId - minId + 1;
        long chunkSize = Math.max(1L, (long) Math.ceil((double) total / this.gridSize));

        for (int i = 0; i < this.gridSize; i++) {
            long start = minId + (long) i * chunkSize;
            long end   = (i == this.gridSize - 1) ? maxId : Math.min(start + chunkSize - 1, maxId);

            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("minId", start);
            ctx.putLong("maxId", end);

            log.info("[MinMaxIdPartitioner] {}[{}] → performanceId [{}, {}]", partitionPrefix, i, start, end);
            partitions.put(partitionPrefix + i, ctx);
        }

        return partitions;
    }
}
