package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OverseaPerformanceRepository extends JpaRepository<OverseaPerformance, Long> {

    Optional<OverseaPerformance> findByTicketmasterId(String ticketmasterId);

    List<OverseaPerformance> findAllByTicketmasterIdIn(List<String> ticketmasterIds);

    // 상세 미수집 회차를 오래된 순으로 — 상세 단계가 한 번 실행에 부를 상한만큼 잘라 쓴다(OverseaDbPartitioner).
    @Query("SELECT o.id FROM OverseaPerformance o WHERE o.detailSyncedAt IS NULL ORDER BY o.id ASC")
    List<Long> findIdsByDetailNotSynced(Pageable pageable);

    @Query("SELECT o.id FROM OverseaPerformance o WHERE o.id BETWEEN :startId AND :endId AND o.detailSyncedAt IS NULL ORDER BY o.id ASC")
    List<Long> findIdsByRangeAndDetailNotSynced(@Param("startId") Long startId, @Param("endId") Long endId);

    boolean existsByOriginSyncedAtIsNull();

    List<OverseaPerformance> findAllByGroupKey(String groupKey);

    @Query("SELECT o FROM OverseaPerformance o WHERE o.originSyncedAt IS NULL AND o.id > :lastId ORDER BY o.id ASC")
    List<OverseaPerformance> findOriginBackfillTargets(@Param("lastId") Long lastId, Pageable pageable);

}
