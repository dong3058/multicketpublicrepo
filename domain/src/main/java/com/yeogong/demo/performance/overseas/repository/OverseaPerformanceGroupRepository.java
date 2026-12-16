package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface OverseaPerformanceGroupRepository extends JpaRepository<OverseaPerformanceGroup, Long> {

    /** 연결된 회차가 하나도 없는 묶음 — 회차가 모두 다른 묶음으로 옮겨간 묶음이다. */
    @Query("""
            SELECT g FROM OverseaPerformanceGroup g
            WHERE NOT EXISTS (SELECT 1 FROM OverseaPerformance o WHERE o.groupId = g.id)
            ORDER BY g.id
            """)
    List<OverseaPerformanceGroup> findEmptyGroups();
}
