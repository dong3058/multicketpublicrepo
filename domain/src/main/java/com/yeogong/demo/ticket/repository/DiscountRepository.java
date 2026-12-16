package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.ticket.entity.Discount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DiscountRepository extends JpaRepository<Discount, Long> {

    List<Discount> findByPerformanceIdAndDeletedFalse(Long performanceId);

    long countByPerformanceIdAndDeletedFalse(Long performanceId);

    List<Discount> findBySeasonIdAndDeletedFalse(Long seasonId);

    @Modifying
    @Query("DELETE FROM Discount d WHERE d.performance.id = :performanceId")
    void deleteAllByPerformanceId(@Param("performanceId") Long performanceId);

    @Modifying
    @Query("UPDATE Discount d SET d.deleted = true WHERE d.performance.id = :performanceId AND d.deleted = false")
    void softDeleteAllByPerformanceId(@Param("performanceId") Long performanceId);
}
