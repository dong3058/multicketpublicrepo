package com.yeogong.demo.report.port;

import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
import java.util.Optional;

/** report 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.report.adapter.ReportPersistenceAdapter}가 맡는다. */
public interface ReportPort {

    int deleteAllByReporterId(Long memberId);

    Optional<Report> findById(Long id);

    Report save(Report entity);

    ReportListResponse getList(ReportListRequest request);
}
