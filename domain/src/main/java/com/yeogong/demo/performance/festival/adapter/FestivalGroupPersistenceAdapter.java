package com.yeogong.demo.performance.festival.adapter;

import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.dto.FestivalPerformancePageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;
import com.yeogong.demo.performance.festival.port.FestivalGroupPort;
import com.yeogong.demo.performance.festival.repository.FestivalGroupQueryRepository;
import com.yeogong.demo.performance.festival.repository.FestivalGroupRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** {@link FestivalGroupPort}의 JPA/QueryDSL/JDBC 구현 — {@link FestivalGroupRepository}, {@link FestivalGroupQueryRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class FestivalGroupPersistenceAdapter implements FestivalGroupPort {

    private final FestivalGroupRepository festivalGroupRepository;
    private final FestivalGroupQueryRepository festivalGroupQueryRepository;

    @Override
    public Optional<FestivalGroup> findById(Long id) {
        return festivalGroupRepository.findById(id);
    }

    @Override
    public List<FestivalGroup> findAllById(Collection<Long> ids) {
        return festivalGroupRepository.findAllById(ids);
    }

    @Override
    public List<FestivalGroup> findByGroupKeyIn(Collection<String> groupKeys) {
        return festivalGroupRepository.findByGroupKeyIn(groupKeys);
    }

    @Override
    public List<FestivalGroup> findByPerformanceCountGreaterThan(int performanceCount) {
        return festivalGroupRepository.findByPerformanceCountGreaterThan(performanceCount);
    }

    @Override
    public List<FestivalGroup> saveAll(Collection<FestivalGroup> groups) {
        return festivalGroupRepository.saveAll(groups);
    }

    @Override
    public List<FestivalPerformanceRow> findFestivalPerformances(LocalDateTime since) {
        return festivalGroupQueryRepository.findFestivalPerformances(since);
    }

    @Override
    public Optional<FestivalPerformanceRow> findFestivalPerformance(Long performanceId) {
        return festivalGroupQueryRepository.findFestivalPerformance(performanceId);
    }

    @Override
    public List<FestivalPerformanceRow> findFestivalPerformancesByGroupId(Long groupId) {
        return festivalGroupQueryRepository.findFestivalPerformancesByGroupId(groupId);
    }

    @Override
    public List<FestivalGroup> findVisibleGroups(LocalDate today) {
        return festivalGroupQueryRepository.findVisibleGroups(today);
    }

    @Override
    public List<FestivalGroup> findAdminGroups(Long cursorId, int limit) {
        return festivalGroupQueryRepository.findAdminGroups(cursorId, limit);
    }

    @Override
    public FestivalPerformancePageResponse findGroupPerformances(Long groupId, LocalDate today,
                                                                 LocalDateTime cursorStartAt, Long cursorId, int size) {
        return festivalGroupQueryRepository.findGroupPerformances(groupId, today, cursorStartAt, cursorId, size);
    }

    @Override
    public void updateFestivalGroupIds(Map<Long, Long> groupIdByPerformanceId) {
        festivalGroupQueryRepository.updateFestivalGroupIds(groupIdByPerformanceId);
    }

    @Override
    public int moveGroupPerformances(Long fromGroupId, Long toGroupId, Map<Long, String> titleByPerformanceId) {
        return festivalGroupQueryRepository.moveGroupPerformances(fromGroupId, toGroupId, titleByPerformanceId);
    }

    @Override
    public int movePerformance(Long performanceId, Long expectedGroupId, Long toGroupId, String title) {
        return festivalGroupQueryRepository.movePerformance(performanceId, expectedGroupId, toGroupId, title);
    }
}
