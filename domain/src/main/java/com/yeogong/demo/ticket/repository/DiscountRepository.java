package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.ticket.entity.Discount;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DiscountRepository extends JpaRepository<Discount, Long> {

    // 시즌을 함께 읽는다 — 예매(TicketOrderTransactionService)는 트랜잭션 없이 할인을 읽은 뒤 시즌의 공연을 확인하므로,
    // 시즌이 지연 로딩 프록시로 남으면 그 자리에서 LazyInitializationException이 난다.
    @Override
    @EntityGraph(attributePaths = "season")
    Optional<Discount> findById(Long id);

    // 복수 조회판 — 예매가 할인 여러 개를 한 번에 읽을 때(TicketOrderTransactionService) 쓴다. findById와 같은 이유로
    // 시즌을 함께 읽지 않으면 LazyInitializationException이 난다.
    @Override
    @EntityGraph(attributePaths = "season")
    List<Discount> findAllById(Iterable<Long> ids);

    List<Discount> findBySeason_PerformanceIdAndDeletedFalse(Long performanceId);

    long countBySeason_PerformanceIdAndDeletedFalse(Long performanceId);

    List<Discount> findBySeasonIdAndDeletedFalse(Long seasonId);

    // 벌크 UPDATE/DELETE는 조인을 쓸 수 없어 공연의 시즌을 서브쿼리로 고른다. 공연 삭제는 시즌을 먼저 삭제 표시하므로
    // 시즌의 deleted로 거르면 안 된다 — 거르면 한 건도 바뀌지 않는다.
    @Modifying
    @Query("DELETE FROM Discount d " +
           "WHERE d.season.id IN (SELECT s.id FROM PerformanceSeason s WHERE s.performance.id = :performanceId)")
    void deleteAllByPerformanceId(@Param("performanceId") Long performanceId);

    @Modifying
    @Query("UPDATE Discount d SET d.deleted = true " +
           "WHERE d.season.id IN (SELECT s.id FROM PerformanceSeason s WHERE s.performance.id = :performanceId) " +
           "AND d.deleted = false")
    void softDeleteAllByPerformanceId(@Param("performanceId") Long performanceId);
}
