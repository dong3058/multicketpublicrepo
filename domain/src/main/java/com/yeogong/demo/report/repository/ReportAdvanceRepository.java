package com.yeogong.demo.report.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.member.domain.entity.QMember;
import com.yeogong.demo.performance.QPerformance;
import com.yeogong.demo.report.QReport;
import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.dto.ReportListDto;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 관리자 신고 목록 조회 — {@code InquiryAdvanceRepository}와 동일하게 커서(id 내림차순) 기반으로
 * 11건을 조회해 10건 초과 여부로 hasNext를 판단한다.
 */
@RequiredArgsConstructor
@Repository
public class ReportAdvanceRepository {

    private static final int PAGE_SIZE = 10;

    private final JPAQueryFactory jpaQueryFactory;

    private static final QReport report = QReport.report;
    private static final QMember reporter = new QMember("reporter");
    private static final QPerformance performance = QPerformance.performance;

    public ReportListResponse getList(ReportListRequest request) {
        BooleanBuilder builder = buildFilter(request);

        List<Report> reports = jpaQueryFactory
                .select(report)
                .from(report)
                .leftJoin(report.reporter, reporter).fetchJoin()
                .leftJoin(report.performance, performance).fetchJoin()
                .where(builder)
                .orderBy(report.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = reports.size() > PAGE_SIZE;
        List<ReportListDto> data = (hasNext ? reports.subList(0, PAGE_SIZE) : reports)
                .stream()
                .map(ReportListDto::from)
                .toList();

        return new ReportListResponse(data, hasNext,
                request.getStatus(), request.getCreateDate(), request.getPerformanceId());
    }

    private BooleanBuilder buildFilter(ReportListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(report.id.lt(request.getCursorId() == 0 ? Long.MAX_VALUE : request.getCursorId()));

        if (request.getStatus() != null) {
            builder.and(report.status.eq(request.getStatus()));
        }
        if (request.getPerformanceId() != null) {
            builder.and(report.performance.id.eq(request.getPerformanceId()));
        }
        if (request.getCreateDate() != null) {
            builder.and(report.createDate.goe(request.getCreateDate().atStartOfDay())
                    .and(report.createDate.lt(request.getCreateDate().plusDays(1).atStartOfDay())));
        }
        return builder;
    }
}
