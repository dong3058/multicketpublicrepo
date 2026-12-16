package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.GroupCard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;

import java.util.List;

/**
 * 묶음 재계산 Worker Step의 Writer — 청크(최대 {@code GROUP_CHUNK_SIZE}개 묶음)에 걸쳐 Processor가 계산한 결과를 모아
 * 카드 값·회차 연결·옛 묶음 표시를 각각 한 번의 JDBC batch로 저장한다. 별도 트랜잭션 없이 청크 트랜잭션에 합류한다.
 */
@Slf4j
@RequiredArgsConstructor
public class OverseaGroupRefreshWriter implements ItemWriter<OverseaGroupRefreshItem> {

    private final OverseaPerformanceGroupJdbcRepository groupJdbcRepository;

    @Override
    public void write(Chunk<? extends OverseaGroupRefreshItem> chunk) {
        List<? extends OverseaGroupRefreshItem> items = chunk.getItems();
        List<GroupCard> cards = items.stream()
                .map(item -> new GroupCard(item.groupId(), item.snapshot()))
                .toList();
        var assignments = items.stream().flatMap(item -> item.assignments().stream()).toList();
        var merges = items.stream().flatMap(item -> item.merges().stream()).toList();

        groupJdbcRepository.updateCards(cards);
        groupJdbcRepository.assignGroups(assignments);
        groupJdbcRepository.markMerged(merges);
        log.info("[TicketmasterBatch] 묶음 재계산 청크 저장 — 묶음 {}개, 회차 재연결 {}건, 옛 묶음 표시 {}건",
                cards.size(), assignments.size(), merges.size());
    }
}
