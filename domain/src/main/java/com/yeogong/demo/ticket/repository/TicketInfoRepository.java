package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.ticket.entity.TicketInfo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TicketInfoRepository extends JpaRepository<TicketInfo, Long> {

    List<TicketInfo> findBySeason_PerformanceId(Long performanceId);

    List<TicketInfo> findBySeason_PerformanceIdAndDeletedFalse(Long performanceId);

    // 벌크 UPDATE/DELETE는 조인을 쓸 수 없어 공연의 시즌을 서브쿼리로 고른다. 공연 삭제는 시즌을 먼저 삭제 표시하므로
    // 시즌의 deleted로 거르면 안 된다 — 거르면 한 건도 바뀌지 않는다.
    @Modifying
    @Query("DELETE FROM TicketInfo ti " +
           "WHERE ti.season.id IN (SELECT s.id FROM PerformanceSeason s WHERE s.performance.id = :performanceId)")
    void deleteByPerformanceId(@Param("performanceId") Long performanceId);

    @Modifying
    @Query("UPDATE TicketInfo ti SET ti.deleted = true " +
           "WHERE ti.season.id IN (SELECT s.id FROM PerformanceSeason s WHERE s.performance.id = :performanceId) " +
           "AND ti.deleted = false")
    void softDeleteAllByPerformanceId(@Param("performanceId") Long performanceId);

    boolean existsBySeason_PerformanceIdAndTicketType(Long performanceId, String ticketType);

    List<TicketInfo> findBySeasonIdAndDeletedFalse(Long seasonId);

    // 가격은 회차가 속한 시즌의 티켓 종류에서 찾는다 — 오픈런은 시즌마다 가격이 다를 수 있다.
    @Query("SELECT ti FROM TicketInfo ti " +
           "WHERE ti.season.id = " +
           "  (SELECT td.season.id FROM TicketDate td WHERE td.id = :ticketDateId) " +
           "AND ti.ticketType = :ticketType AND ti.deleted = false")
    Optional<TicketInfo> findByTicketDateIdAndTicketType(
            @Param("ticketDateId") Long ticketDateId,
            @Param("ticketType") String ticketType);
}
