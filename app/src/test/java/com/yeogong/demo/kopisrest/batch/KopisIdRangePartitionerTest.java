package com.yeogong.demo.kopisrest.batch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.item.ExecutionContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("KopisIdRangePartitioner")
class KopisIdRangePartitionerTest {

    @Test
    @DisplayName("[1, 100]을 4등분하면 경계가 맞물리지 않고 전체 구간을 커버한다")
    void partition_splitsRangeEvenlyWithoutGaps() {
        KopisIdRangePartitioner partitioner = new KopisIdRangePartitioner("test", 1L, 100L);

        Map<String, ExecutionContext> partitions = partitioner.partition(4);

        assertThat(partitions).hasSize(4);
        long coveredMin = partitions.values().stream().mapToLong(c -> c.getLong("partitionMinId")).min().orElseThrow();
        long coveredMax = partitions.values().stream().mapToLong(c -> c.getLong("partitionMaxId")).max().orElseThrow();
        assertThat(coveredMin).isEqualTo(1L);
        assertThat(coveredMax).isEqualTo(100L);

        // 각 파티션 구간이 서로 겹치지 않는지 — min 기준 정렬 후 이전 파티션 max+1 == 다음 파티션 min
        List<long[]> ranges = partitions.values().stream()
                .map(c -> new long[]{c.getLong("partitionMinId"), c.getLong("partitionMaxId")})
                .sorted((a, b) -> Long.compare(a[0], b[0]))
                .toList();
        for (int i = 1; i < ranges.size(); i++) {
            assertThat(ranges.get(i)[0]).isEqualTo(ranges.get(i - 1)[1] + 1);
        }
    }

    @Test
    @DisplayName("minId/maxId가 null이면(대상 없음) 모든 파티션이 빈 구간(min=1, max=0)이다")
    void partition_noTarget_producesEmptyRangesForAllPartitions() {
        KopisIdRangePartitioner partitioner = new KopisIdRangePartitioner("test", null, null);

        Map<String, ExecutionContext> partitions = partitioner.partition(4);

        assertThat(partitions).hasSize(4);
        partitions.values().forEach(ctx -> {
            assertThat(ctx.getLong("partitionMinId")).isEqualTo(1L);
            assertThat(ctx.getLong("partitionMaxId")).isEqualTo(0L);
        });
    }

    @Test
    @DisplayName("minId == maxId(대상 1건)이면 파티션 하나만 그 id를 담당하고 나머지는 빈 구간이다")
    void partition_singleId_oneNonEmptyPartition() {
        KopisIdRangePartitioner partitioner = new KopisIdRangePartitioner("test", 5L, 5L);

        Map<String, ExecutionContext> partitions = partitioner.partition(4);

        long nonEmptyCount = partitions.values().stream()
                .filter(c -> c.getLong("partitionMinId") <= c.getLong("partitionMaxId"))
                .count();
        assertThat(nonEmptyCount).isEqualTo(1);
    }
}
