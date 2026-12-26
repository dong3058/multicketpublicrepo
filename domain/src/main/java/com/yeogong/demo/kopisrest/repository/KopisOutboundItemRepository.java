package com.yeogong.demo.kopisrest.repository;

import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItemStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface KopisOutboundItemRepository extends JpaRepository<KopisOutboundItem, Long> {

    long countByGubunAndTargetDate(KopisOutboundGubun gubun, LocalDate targetDate);

    /** 0건일 때 넣는 더미 행(sortKey=0) 존재 여부 — {@code KopisSendService}의 totCnt=0 헤더 판정용. */
    boolean existsByGubunAndTargetDateAndSortKey(KopisOutboundGubun gubun, LocalDate targetDate, Long sortKey);

    /**
     * 집계(DAILY_SUM/MONTHLY_SUM) 추출 파티션 하나가 이미 스테이징됐는지 — 집계 행의 sortKey는 회차 id라 회차의
     * 공연으로 파티션 범위(performance_id 구간)를 판정한다. 0건 더미 행(sortKey=0)은 회차가 없어 걸리지 않는다
     * ({@code KopisSummaryExtractionService.stageAggregates} 참고).
     */
    @Query("""
        SELECT CASE WHEN COUNT(k) > 0 THEN TRUE ELSE FALSE END
        FROM KopisOutboundItem k, TicketDate td JOIN td.season s
        WHERE td.id = k.sortKey
          AND k.gubun = :gubun
          AND k.targetDate = :targetDate
          AND s.performance.id BETWEEN :minPerformanceId AND :maxPerformanceId
        """)
    boolean existsStagedSummary(@Param("gubun") KopisOutboundGubun gubun,
                                @Param("targetDate") LocalDate targetDate,
                                @Param("minPerformanceId") Long minPerformanceId,
                                @Param("maxPerformanceId") Long maxPerformanceId);

    long countByGubunAndTargetDateAndStatus(KopisOutboundGubun gubun, LocalDate targetDate, KopisOutboundItemStatus status);

    /** 다음 전송 청크 — sortKey(ticketList=orderId, 집계=생성 순번) 오름차순으로 PENDING 상위 N건. */
    List<KopisOutboundItem> findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
            KopisOutboundGubun gubun, LocalDate targetDate, KopisOutboundItemStatus status, Pageable pageable);
}
