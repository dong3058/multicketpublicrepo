package com.yeogong.demo.performancenotice.repository;

import com.yeogong.demo.performancenotice.PerformanceNotice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PerformanceNoticeRepository extends JpaRepository<PerformanceNotice, Long> {

    // CheckIsWriterAop(ContentType.PERFORMANCE_NOTICE) 전용 — 공지가 없으면 빈 값, 공연 작성자가 없으면(KOPIS 수집 공연) null.
    @Query("SELECT p.member.id FROM PerformanceNotice n JOIN n.performance p WHERE n.id = :id")
    Optional<Long> findOwnerIdByNoticeId(@Param("id") Long id);
}
