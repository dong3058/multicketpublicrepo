package com.yeogong.demo.performance.festival.port;

import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.dto.FestivalPerformancePageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface FestivalGroupPort {

    Optional<FestivalGroup> findById(Long id);

    List<FestivalGroup> findAllById(Collection<Long> ids);

    List<FestivalGroup> findByGroupKeyIn(Collection<String> groupKeys);

    List<FestivalGroup> findByPerformanceCountGreaterThan(int performanceCount);

    List<FestivalGroup> saveAll(Collection<FestivalGroup> groups);

    List<FestivalPerformanceRow> findFestivalPerformances(LocalDateTime since);

    Optional<FestivalPerformanceRow> findFestivalPerformance(Long performanceId);

    List<FestivalPerformanceRow> findFestivalPerformancesByGroupId(Long groupId);

    List<FestivalGroup> findVisibleGroups(LocalDate today);

    List<FestivalGroup> findAdminGroups(Long cursorId, int limit);

    FestivalPerformancePageResponse findGroupPerformances(Long groupId, LocalDate today,
                                                          LocalDateTime cursorStartAt, Long cursorId, int size);

    void updateFestivalGroupIds(Map<Long, Long> groupIdByPerformanceId);

    int moveGroupPerformances(Long fromGroupId, Long toGroupId, Map<Long, String> titleByPerformanceId);

    int movePerformance(Long performanceId, Long expectedGroupId, Long toGroupId, String title);
}
