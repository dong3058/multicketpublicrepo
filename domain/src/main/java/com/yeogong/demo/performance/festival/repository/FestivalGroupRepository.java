package com.yeogong.demo.performance.festival.repository;

import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface FestivalGroupRepository extends JpaRepository<FestivalGroup, Long> {

    List<FestivalGroup> findByGroupKeyIn(Collection<String> groupKeys);

    List<FestivalGroup> findByPerformanceCountGreaterThan(int performanceCount);
}
