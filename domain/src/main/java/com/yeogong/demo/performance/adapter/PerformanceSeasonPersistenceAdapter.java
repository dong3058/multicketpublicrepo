package com.yeogong.demo.performance.adapter;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link PerformanceSeasonPort}의 JPA 구현 — {@link PerformanceSeasonRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class PerformanceSeasonPersistenceAdapter implements PerformanceSeasonPort {

    private final PerformanceSeasonRepository performanceSeasonRepository;

    @Override
    public Optional<PerformanceSeason> findById(Long id) {
        return performanceSeasonRepository.findById(id);
    }

    @Override
    public List<PerformanceSeason> findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(Long performanceId) {
        return performanceSeasonRepository.findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(performanceId);
    }

    @Override
    public List<PerformanceSeason> findByPerformanceIdInAndDeletedFalseOrderBySeasonNoAsc(Collection<Long> performanceIds) {
        return performanceSeasonRepository.findByPerformanceIdInAndDeletedFalseOrderBySeasonNoAsc(performanceIds);
    }

    @Override
    public List<Long> findPerformanceIdsPastSeasonBoundary(LocalDateTime now) {
        return performanceSeasonRepository.findPerformanceIdsPastSeasonBoundary(now);
    }

    @Override
    public PerformanceSeason save(PerformanceSeason entity) {
        return performanceSeasonRepository.save(entity);
    }

    @Override
    public void softDeleteAllByPerformanceId(Long performanceId) {
        performanceSeasonRepository.softDeleteAllByPerformanceId(performanceId);
    }
}
