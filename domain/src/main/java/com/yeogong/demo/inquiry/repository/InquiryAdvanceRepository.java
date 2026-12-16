package com.yeogong.demo.inquiry.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.QInquiry;
import com.yeogong.demo.inquiry.dto.InquiryListDto;
import com.yeogong.demo.inquiry.dto.InquiryListRequest;
import com.yeogong.demo.inquiry.dto.InquiryListResponse;
import com.yeogong.demo.member.domain.entity.QMember;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;

@RequiredArgsConstructor
@Repository
public class InquiryAdvanceRepository {

    private final JPAQueryFactory jpaQueryFactory;

    private static final QInquiry inquiry = QInquiry.inquiry;
    private static final QMember member = QMember.member;

    public InquiryListResponse getList(InquiryListRequest request) {
        BooleanBuilder builder = buildFilter(request);

        List<Inquiry> inquiries = jpaQueryFactory
                .select(inquiry)
                .from(inquiry)
                .leftJoin(inquiry.writer, member).fetchJoin()
                .where(builder)
                .orderBy(inquiry.id.desc())
                .limit(11)
                .fetch();

        boolean hasNext = inquiries.size() > 10;
        List<InquiryListDto> data = (hasNext ? inquiries.subList(0, 10) : inquiries)
                .stream()
                .map(InquiryListDto::from)
                .toList();

        return new InquiryListResponse(data, hasNext,
                request.getInquiryType(), request.getInquiryStatus(), request.getCreateDate());
    }

    public InquiryListResponse getListByWriter(InquiryListRequest request, Long writerId) {
        BooleanBuilder builder = buildFilter(request);
        builder.and(inquiry.writer.id.eq(writerId));

        List<Inquiry> inquiries = jpaQueryFactory
                .select(inquiry)
                .from(inquiry)
                .leftJoin(inquiry.writer, member).fetchJoin()
                .where(builder)
                .orderBy(inquiry.id.desc())
                .limit(11)
                .fetch();

        boolean hasNext = inquiries.size() > 10;
        List<InquiryListDto> data = (hasNext ? inquiries.subList(0, 10) : inquiries)
                .stream()
                .map(InquiryListDto::from)
                .toList();

        return new InquiryListResponse(data, hasNext,
                request.getInquiryType(), request.getInquiryStatus(), request.getCreateDate());
    }

    private BooleanBuilder buildFilter(InquiryListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(inquiry.id.lt(request.getCursorId() == 0 ? Long.MAX_VALUE : request.getCursorId()));

        if (request.getInquiryType() != null) {
            builder.and(inquiry.inquiryType.eq(request.getInquiryType()));
        }
        if (request.getInquiryStatus() != null) {
            builder.and(inquiry.inquiryStatus.eq(request.getInquiryStatus()));
        }
        if (request.getCreateDate() != null) {
            builder.and(inquiry.createDate.goe(request.getCreateDate().atStartOfDay())
                    .and(inquiry.createDate.lt(request.getCreateDate().plusDays(1).atStartOfDay())));
        }
        return builder;
    }
}
