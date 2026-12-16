package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverseaDbPartitionerTest {

    @Mock private OverseaPerformanceRepository repository;

    @Test
    @DisplayName("상한만큼의 오래된 미수집 회차 id 구간만 파티션으로 나눈다")
    void partitionsOnlyUpToCap() {
        // 상한 3건 — 리포지토리는 오래된 순 3건(10, 11, 40)만 돌려준다
        when(repository.findIdsByDetailNotSynced(PageRequest.of(0, 3))).thenReturn(List.of(10L, 11L, 40L));

        Map<String, ExecutionContext> partitions = new OverseaDbPartitioner(repository, 2, 3).partition(2);

        assertThat(partitions).hasSize(2);
        long covered = partitions.values().stream().mapToLong(c -> c.getLong("limit")).sum();
        long minOffset = partitions.values().stream().mapToLong(c -> c.getLong("offset")).min().orElseThrow();
        assertThat(minOffset).isEqualTo(10L);
        assertThat(minOffset + covered - 1).isGreaterThanOrEqualTo(40L).isLessThan(42L);
    }

    @Test
    @DisplayName("미수집 회차가 없으면 빈 파티션 하나를 만든다")
    void noTargets_emptyPartition() {
        when(repository.findIdsByDetailNotSynced(PageRequest.of(0, 1200))).thenReturn(List.of());

        Map<String, ExecutionContext> partitions = new OverseaDbPartitioner(repository, 4, 1200).partition(4);

        assertThat(partitions).hasSize(1);
        assertThat(partitions.values().iterator().next().getLong("limit")).isZero();
    }
}
