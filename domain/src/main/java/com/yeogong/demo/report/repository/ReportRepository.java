package com.yeogong.demo.report.repository;

import com.yeogong.demo.report.Report;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, Long> {

    /** 회원 탈퇴 시 그 회원이 작성한 신고를 행째 지운다 — 관리자 쪽 참조는 느슨한 값으로 남는다. */
    @Modifying
    @Query("DELETE FROM Report x WHERE x.reporter.id = :memberId")
    int deleteAllByReporterId(@Param("memberId") Long memberId);
}
