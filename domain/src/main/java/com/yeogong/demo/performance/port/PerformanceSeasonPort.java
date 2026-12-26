package com.yeogong.demo.performance.port;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** performance_season 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA 접근은 {@link com.yeogong.demo.performance.adapter.PerformanceSeasonPersistenceAdapter}가 맡는다. */
public interface PerformanceSeasonPort {

    Optional<PerformanceSeason> findById(Long id);

    List<PerformanceSeason> findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(Long performanceId);

    List<PerformanceSeason> findByPerformanceIdInAndDeletedFalseOrderBySeasonNoAsc(Collection<Long> performanceIds);

    List<Long> findPerformanceIdsPastSeasonBoundary(LocalDateTime now);

    PerformanceSeason save(PerformanceSeason entity);

    void softDeleteAllByPerformanceId(Long performanceId);
}
