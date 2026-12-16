package com.yeogong.demo.settlement.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.member.domain.entity.QMember;
import com.yeogong.demo.performance.QPerformance;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.dto.SettlementListDto;
import com.yeogong.demo.settlement.dto.SettlementListRequest;
import com.yeogong.demo.settlement.dto.SettlementListResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.yeogong.demo.settlement.QSettlement.settlement;

/**
 * 관리자용 정산 목록 커서 조회 — {@link com.yeogong.demo.report.repository.ReportAdvanceRepository}와
 * 동일하게 id 내림차순 커서 페이지네이션을 쓴다. {@link SettlementAdvanceRepository}는 창작자용(공연 하나의
 * 회차 하나에 대응하는 단건 조회)이라 목적이 달라 별도 클래스로 둔다.
 */
@RequiredArgsConstructor
@Repository
public class SettlementAdminRepository {

    private static final int PAGE_SIZE = 10;

    private final JPAQueryFactory jpaQueryFactory;

    private static final QMember creator = new QMember("creator");
    private static final QPerformance performance = QPerformance.performance;

    public SettlementListResponse getList(SettlementListRequest request) {
        BooleanBuilder builder = buildFilter(request);

        List<Settlement> settlements = jpaQueryFactory
                .select(settlement)
                .from(settlement)
                // 키워드 필터용 조인만 하고 fetch join은 하지 않는다 — 탈퇴로 member row가 없으면 fetch join
                // 결과가 null이 되어 SettlementListDto의 creatorId 접근이 NPE가 난다(MemberFallback 참고).
                .leftJoin(settlement.creator, creator)
                .leftJoin(settlement.performance, performance).fetchJoin()
                .where(builder)
                .orderBy(settlement.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = settlements.size() > PAGE_SIZE;
        List<SettlementListDto> data = (hasNext ? settlements.subList(0, PAGE_SIZE) : settlements)
                .stream()
                .map(SettlementListDto::from)
                .toList();

        return new SettlementListResponse(data, hasNext,
                request.getCreateDate(), request.getKeyword(), request.getStatus());
    }

    private BooleanBuilder buildFilter(SettlementListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(settlement.id.lt(request.getCursorId() == 0 ? Long.MAX_VALUE : request.getCursorId()));

        if (request.getCreateDate() != null) {
            builder.and(settlement.createDate.goe(request.getCreateDate().atStartOfDay())
                    .and(settlement.createDate.lt(request.getCreateDate().plusDays(1).atStartOfDay())));
        }
        if (request.getKeyword() != null && !request.getKeyword().isBlank()) {
            builder.and(creator.email.contains(request.getKeyword())
                    .or(creator.nickName.contains(request.getKeyword())));
        }
        if (request.getStatus() != null) {
            builder.and(settlement.status.eq(request.getStatus()));
        }
        return builder;
    }
}
