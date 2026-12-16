package com.yeogong.demo.performance.festival.service;

import com.yeogong.demo.event.event.FestivalCardCacheEvictEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.domain.FestivalGroupKey;
import com.yeogong.demo.performance.festival.domain.FestivalGroupSnapshot;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;
import com.yeogong.demo.performance.festival.port.FestivalGroupPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 축제 공연을 축제 카드(festival_group)로 다시 묶는다 — KOPIS 수집 배치 마지막 단계가 매일 부른다.
 *
 * <p>대상은 작년 1월 1일 이후 시작하는 축제 공연이다. 묶음 키({@link FestivalGroupKey})가 같은 공연을 한 묶음에 넣되,
 * 관리자가 소속을 정한 공연(합치기·소속 변경)은 키를 계산하지 않고 지금 묶음에 둔다. 축제 공연 수가 많지 않아 파티셔닝 없이 한 트랜잭션으로 처리한다 —
 * 실패해도 공연 수집 결과는 앞 단계에서 이미 커밋됐고, 다음 날 배치가 다시 계산한다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FestivalGroupingService {

    private final FestivalGroupPort festivalGroupPort;
    private final OutboxEventPublisher outboxEventPublisher;

    @Transactional
    public FestivalRegroupResult regroup(LocalDate today) {
        LocalDateTime since = LocalDate.of(today.getYear() - 1, 1, 1).atStartOfDay();
        List<FestivalPerformanceRow> rows = festivalGroupPort.findFestivalPerformances(since);

        Map<Boolean, List<FestivalPerformanceRow>> rowsByPinned = rows.stream()
                .collect(Collectors.partitioningBy(FestivalPerformanceRow::isPinned));
        List<FestivalPerformanceRow> pinnedRows = rowsByPinned.get(true);
        // 소속이 정해진 공연은 키 묶음을 만들지 않는다 — 넣으면 공연 없는 묶음 행이 키마다 생긴다.
        Map<String, List<FestivalPerformanceRow>> rowsByKey = rowsByPinned.get(false).stream()
                .collect(Collectors.groupingBy(FestivalGroupKey::of, LinkedHashMap::new, Collectors.toList()));

        Map<String, FestivalGroup> groupByKey = festivalGroupPort.findByGroupKeyIn(rowsByKey.keySet()).stream()
                .collect(Collectors.toMap(FestivalGroup::getGroupKey, Function.identity()));
        List<FestivalGroup> newGroups = rowsByKey.entrySet().stream()
                .filter(e -> !groupByKey.containsKey(e.getKey()))
                .map(e -> FestivalGroup.create(e.getKey(), e.getValue().get(0).startYear()))
                .toList();
        festivalGroupPort.saveAll(newGroups).forEach(g -> groupByKey.put(g.getGroupKey(), g));

        Map<Long, FestivalGroup> groupById = groupByKey.values().stream()
                .collect(Collectors.toMap(FestivalGroup::getId, Function.identity()));
        Set<Long> pinnedOnlyGroupIds = pinnedRows.stream()
                .map(FestivalPerformanceRow::festivalGroupId)
                .filter(id -> !groupById.containsKey(id))
                .collect(Collectors.toSet());
        if (!pinnedOnlyGroupIds.isEmpty()) {
            festivalGroupPort.findAllById(pinnedOnlyGroupIds).forEach(g -> groupById.put(g.getId(), g));
        }

        Map<Long, List<FestivalPerformanceRow>> rowsByGroupId = new LinkedHashMap<>();
        rowsByKey.forEach((key, keyRows) -> rowsByGroupId
                .computeIfAbsent(groupByKey.get(key).getId(), id -> new ArrayList<>()).addAll(keyRows));
        for (FestivalPerformanceRow row : pinnedRows) {
            if (!groupById.containsKey(row.festivalGroupId())) {
                log.warn("[FestivalGrouping] 소속이 정해진 묶음이 없음 — performanceId={}, groupId={}",
                        row.id(), row.festivalGroupId());
                continue;
            }
            rowsByGroupId.computeIfAbsent(row.festivalGroupId(), id -> new ArrayList<>()).add(row);
        }

        Map<Long, Long> changes = new HashMap<>();
        rowsByGroupId.forEach((groupId, groupRows) -> groupRows.stream()
                .filter(row -> !groupId.equals(row.festivalGroupId()))
                .forEach(row -> changes.put(row.id(), groupId)));
        if (!changes.isEmpty()) {
            festivalGroupPort.updateFestivalGroupIds(changes);
        }

        rowsByGroupId.forEach((groupId, groupRows) ->
                groupById.get(groupId).applySnapshot(FestivalGroupSnapshot.of(groupRows)));

        int cleared = 0;
        for (FestivalGroup group : festivalGroupPort.findByPerformanceCountGreaterThan(0)) {
            if (!rowsByGroupId.containsKey(group.getId()) && group.getFestivalYear() >= since.getYear()) {
                group.clearPerformances();
                cleared++;
            }
        }

        outboxEventPublisher.publish(OutboxEventType.FESTIVAL_CARD_CACHE_EVICT, new FestivalCardCacheEvictEvent());

        FestivalRegroupResult result = new FestivalRegroupResult(
                rows.size(), rowsByGroupId.size(), newGroups.size(), changes.size(), cleared);
        log.info("[FestivalGrouping] 재계산 완료 — {}", result);
        return result;
    }

    public record FestivalRegroupResult(int performances, int groups, int createdGroups, int reassigned,
                                        int clearedGroups) {
    }
}
