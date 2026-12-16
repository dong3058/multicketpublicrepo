package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.domain.OverseaGroupSnapshot;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.GroupCard;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.IdPair;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.item.Chunk;

import java.util.List;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OverseaGroupRefreshWriterTest {

    @Mock private OverseaPerformanceGroupJdbcRepository groupJdbcRepository;

    private static OverseaGroupSnapshot snapshot(String ticketmasterId) {
        return new OverseaGroupSnapshot(ticketmasterId, "Show", null, null, null, null, null, null, null,
                null, null, null, null, 1);
    }

    @Test
    @DisplayName("청크의 카드 값·회차 연결·옛 묶음 표시를 각각 한 번의 일괄 저장으로 모은다")
    void writesChunkInBatches() {
        OverseaGroupSnapshot s1 = snapshot("TM-1");
        OverseaGroupSnapshot s2 = snapshot("TM-2");
        Chunk<OverseaGroupRefreshItem> chunk = new Chunk<>(List.of(
                new OverseaGroupRefreshItem(10L, s1, List.of(new IdPair(3L, 10L)), List.of(new IdPair(3L, 10L))),
                new OverseaGroupRefreshItem(20L, s2, List.of(new IdPair(5L, 20L), new IdPair(6L, 20L)), List.of())));

        new OverseaGroupRefreshWriter(groupJdbcRepository).write(chunk);

        verify(groupJdbcRepository).updateCards(List.of(new GroupCard(10L, s1), new GroupCard(20L, s2)));
        verify(groupJdbcRepository).assignGroups(List.of(new IdPair(3L, 10L), new IdPair(5L, 20L), new IdPair(6L, 20L)));
        verify(groupJdbcRepository).markMerged(List.of(new IdPair(3L, 10L)));
    }
}
