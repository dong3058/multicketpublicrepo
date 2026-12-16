package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface PerformanceSeasonRepository extends JpaRepository<PerformanceSeason, Long> {

    List<PerformanceSeason> findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(Long performanceId);

    List<PerformanceSeason> findByPerformanceIdInAndDeletedFalseOrderBySeasonNoAsc(Collection<Long> performanceIds);

    @Query("""
        SELECT p.id FROM Performance p
        WHERE p.deleted = false AND p.kopisId IS NULL
          AND p.end_date < :now
          AND EXISTS (SELECT 1 FROM PerformanceSeason s
                      WHERE s.performance.id = p.id AND s.deleted = false AND s.endDate >= :now)
        """)
    List<Long> findPerformanceIdsPastSeasonBoundary(@Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE PerformanceSeason s SET s.deleted = true WHERE s.performance.id = :performanceId AND s.deleted = false")
    void softDeleteAllByPerformanceId(@Param("performanceId") Long performanceId);
}
