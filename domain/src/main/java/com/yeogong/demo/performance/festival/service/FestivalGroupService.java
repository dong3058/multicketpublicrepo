package com.yeogong.demo.performance.festival.service;

import com.yeogong.demo.event.event.FestivalCardCacheEvictEvent;
import com.yeogong.demo.event.event.PerformanceDetailCacheEvictEvent;
import com.yeogong.demo.exception.ResourceConflictException;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.domain.FestivalGroupSnapshot;
import com.yeogong.demo.performance.festival.dto.FestivalAdminCardResponse;
import com.yeogong.demo.performance.festival.dto.FestivalAdminCardPageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalCardResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceGroupResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformancePageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;
import com.yeogong.demo.performance.festival.port.FestivalGroupPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** 연극제·축제 탭 조회와 관리자 숨기기·합치기·공연 소속 변경. */
@Service
@RequiredArgsConstructor
public class FestivalGroupService {

    private final FestivalGroupPort festivalGroupPort;
    private final FestivalCardCacheService festivalCardCacheService;
    private final OutboxEventPublisher outboxEventPublisher;

    /** 그날 노출할 카드 전체 — 캐시가 차 있으면 DB를 읽지 않는다. */
    public List<FestivalCardResponse> getCards() {
        return festivalCardCacheService.get(LocalDate.now());
    }

    /** 숨긴 카드는 없는 카드로 본다. */
    @Transactional(readOnly = true)
    public FestivalPerformancePageResponse getPerformances(Long groupId, LocalDateTime cursorStartAt, Long cursorId,
                                                           int size) {
        assertCursorPair(cursorStartAt, cursorId);
        FestivalGroup group = findGroup(groupId);
        if (group.isHidden()) {
            throw new ResourceNotFoundException("축제 카드를 찾을 수 없습니다. id=" + groupId);
        }
        return festivalGroupPort.findGroupPerformances(group.getId(), LocalDate.now(), cursorStartAt, cursorId, size);
    }

    @Transactional(readOnly = true)
    public FestivalAdminCardPageResponse getAdminCards(Long cursorId, int size) {
        List<FestivalGroup> groups = festivalGroupPort.findAdminGroups(cursorId, size + 1);
        boolean hasNext = groups.size() > size;
        List<FestivalAdminCardResponse> items = groups.stream()
                .limit(size)
                .map(FestivalAdminCardResponse::from)
                .toList();
        return FestivalAdminCardPageResponse.of(items, hasNext);
    }

    @Transactional
    public FestivalAdminCardResponse updateHidden(Long groupId, boolean hidden) {
        FestivalGroup group = findGroup(groupId);
        group.updateHidden(hidden);
        evictCardCache();
        return FestivalAdminCardResponse.from(group);
    }

    /**
     * {@code sourceId} 카드의 공연을 모두 {@code targetId} 카드로 옮기고, 공연 한 편 옮기기와 같은 기준으로 공연명의 축제명
     * 부분을 target 카드의 축제명으로 바꾼다. 카드끼리 합치는 게 아니라 공연 소속만 바꾸므로 다음 재계산에도 옮긴 소속이
     * 유지되고, 이후 source 묶음 키로 새로 들어오는 공연은 source 카드에 붙는다.
     */
    @Transactional
    public FestivalAdminCardResponse merge(Long sourceId, Long targetId) {
        FestivalGroup source = findGroup(sourceId);
        FestivalGroup target = findGroup(targetId);
        source.assertMergeableInto(target);
        // 공연명은 target 스냅숏을 다시 계산하기 전 카드 이름 기준으로 정한다 — movePerformance와 같은 순서.
        Map<Long, String> retitled = new LinkedHashMap<>();
        for (FestivalPerformanceRow row : festivalGroupPort.findFestivalPerformancesByGroupId(source.getId())) {
            String title = target.retitle(row.title());
            if (!title.equals(row.title())) {
                retitled.put(row.id(), title);
            }
        }
        festivalGroupPort.moveGroupPerformances(source.getId(), target.getId(), retitled);

        refreshSnapshot(source);
        refreshSnapshot(target);
        evictCardCache();
        // 공연 상세 L1 캐시에 바꾸기 전 공연명이 남지 않게 한다.
        retitled.keySet().forEach(performanceId -> outboxEventPublisher.publish(
                OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT, new PerformanceDetailCacheEvictEvent(performanceId)));
        return FestivalAdminCardResponse.from(target);
    }

    /**
     * 공연 한 편을 {@code targetGroupId} 카드로 옮기고 공연명의 축제명 부분을 그 카드의 축제명으로 바꾼다. 공연명이 카드와
     * 맞아야 카드 이름·회차 계산과 공연 목록에 보이는 이름이 어긋나지 않는다. 다음 재계산에도 옮긴 소속이 유지된다.
     */
    @Transactional
    public FestivalPerformanceGroupResponse movePerformance(Long performanceId, Long targetGroupId) {
        FestivalPerformanceRow row = findFestivalPerformance(performanceId);
        FestivalGroup target = findGroup(targetGroupId);
        row.assertMovableTo(target.getId());
        String title = target.retitle(row.title());
        if (festivalGroupPort.movePerformance(performanceId, row.festivalGroupId(), target.getId(), title) == 0) {
            throw concurrentChange(performanceId);
        }

        refreshSnapshots(row.festivalGroupId(), target.getId());
        evictCardCache();
        // 공연 상세 L1 캐시에 바꾸기 전 공연명이 남지 않게 한다.
        outboxEventPublisher.publish(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT,
                new PerformanceDetailCacheEvictEvent(performanceId));
        return new FestivalPerformanceGroupResponse(performanceId, target.getId(), title);
    }

    private static void assertCursorPair(LocalDateTime cursorStartAt, Long cursorId) {
        if ((cursorStartAt == null) != (cursorId == null)) {
            throw new IllegalArgumentException("cursorStartAt과 cursorId는 함께 보내야 합니다.");
        }
    }

    private void evictCardCache() {
        outboxEventPublisher.publish(OutboxEventType.FESTIVAL_CARD_CACHE_EVICT, new FestivalCardCacheEvictEvent());
    }

    private FestivalGroup findGroup(Long groupId) {
        return festivalGroupPort.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("축제 카드를 찾을 수 없습니다. id=" + groupId));
    }

    private FestivalPerformanceRow findFestivalPerformance(Long performanceId) {
        return festivalGroupPort.findFestivalPerformance(performanceId)
                .orElseThrow(() -> new ResourceNotFoundException("축제 공연을 찾을 수 없습니다. id=" + performanceId));
    }

    private static ResourceConflictException concurrentChange(Long performanceId) {
        return new ResourceConflictException("다른 요청이 먼저 공연 소속을 바꿨습니다. 다시 조회해 주세요. performanceId=" + performanceId);
    }

    /** 소속이 바뀐 카드들의 카드 값을 다시 계산한다. 지금 카드가 없던 공연(null)은 건너뛴다. */
    private void refreshSnapshots(Long... groupIds) {
        List<Long> ids = Stream.of(groupIds).filter(Objects::nonNull).toList();
        festivalGroupPort.findAllById(ids).forEach(this::refreshSnapshot);
    }

    private void refreshSnapshot(FestivalGroup group) {
        List<FestivalPerformanceRow> rows = festivalGroupPort.findFestivalPerformancesByGroupId(group.getId());
        if (rows.isEmpty()) {
            group.clearPerformances();
        } else {
            group.applySnapshot(FestivalGroupSnapshot.of(rows));
        }
    }
}
