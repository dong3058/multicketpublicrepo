package com.yeogong.demo.report.adapter;

import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
import com.yeogong.demo.report.port.ReportPort;
import com.yeogong.demo.report.repository.ReportAdvanceRepository;
import com.yeogong.demo.report.repository.ReportRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link ReportPort}의 JPA/QueryDSL 구현 — {@link ReportRepository}, {@link ReportAdvanceRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class ReportPersistenceAdapter implements ReportPort {

    private final ReportRepository reportRepository;
    private final ReportAdvanceRepository reportAdvanceRepository;

    @Override
    public int deleteAllByReporterId(Long memberId) {
        return reportRepository.deleteAllByReporterId(memberId);
    }

    @Override
    public Optional<Report> findById(Long id) {
        return reportRepository.findById(id);
    }

    @Override
    public Report save(Report entity) {
        return reportRepository.save(entity);
    }

    @Override
    public ReportListResponse getList(ReportListRequest request) {
        return reportAdvanceRepository.getList(request);
    }
}
