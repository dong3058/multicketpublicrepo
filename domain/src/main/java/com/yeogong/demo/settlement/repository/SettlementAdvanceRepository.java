package com.yeogong.demo.settlement.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.CreatorSettlementListDto;
import com.yeogong.demo.settlement.dto.CreatorSettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.yeogong.demo.settlement.QSettlement.settlement;

/**
 * 창작자용 정산 내역 조회 — {@link #getSettlementForRound}의 소유권 검증은 호출부
 * ({@code CreatorService}의 {@code @IsWriter})가 performanceId 기준으로 이미 수행하므로 여기서는
 * creator id를 별도로 필터링하지 않는다. 반면 {@link #getListForCreator}(전체 정산 목록)는
 * 특정 performanceId 하나로 좁혀 들어오는 화면이 아니라 creator id 자체가 유일한 소유권
 * 경계라 조회 조건에 직접 넣는다 — {@link SettlementAdminRepository}(관리자용, 전체 창작자 대상)와
 * 같은 커서 페이지네이션(id 내림차순) 패턴을 쓰되 creator id 조건만 추가된 셈이다.
 */
@Repository
@RequiredArgsConstructor
public class SettlementAdvanceRepository {

    private static final int PAGE_SIZE = 10;

    private final JPAQueryFactory queryFactory;

    /**
     * 공연 하나의 회차 하나에 대응하는 정산 1건 — 정산은 회차 id마다 최대 1건만 생성되므로
     * 해당 회차에 아직 정산이 생성되지 않았으면 null을 반환한다.
     */
    @Transactional(readOnly = true)
    public SettlementItemDto getSettlementForRound(Long performanceId, Long ticketDateId) {
        Settlement result = queryFactory.selectFrom(settlement)
                .join(settlement.performance).fetchJoin()
                .where(settlement.performance.id.eq(performanceId)
                        .and(settlement.ticketDateId.eq(ticketDateId)))
                .fetchOne();

        return result == null ? null : SettlementItemDto.from(result);
    }

    /**
     * 창작자의 전체 정산 목록. cursorId(정산 id) 내림차순 페이지네이션이며, 첫 페이지는
     * 0을 쓴다({@link SettlementAdminRepository#getList}와 동일 규칙). status/performanceId는
     * 선택 필터다.
     */
    @Transactional(readOnly = true)
    public CreatorSettlementListResponse getListForCreator(Long creatorId, Long cursorId,
                                                             SettlementStatus status, Long performanceId) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(settlement.creator.id.eq(creatorId));
        builder.and(settlement.id.lt(cursorId == null || cursorId == 0 ? Long.MAX_VALUE : cursorId));
        if (status != null) {
            builder.and(settlement.status.eq(status));
        }
        if (performanceId != null) {
            builder.and(settlement.performance.id.eq(performanceId));
        }

        List<Settlement> settlements = queryFactory
                .selectFrom(settlement)
                .join(settlement.performance).fetchJoin()
                .where(builder)
                .orderBy(settlement.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = settlements.size() > PAGE_SIZE;
        List<CreatorSettlementListDto> data = (hasNext ? settlements.subList(0, PAGE_SIZE) : settlements)
                .stream()
                .map(CreatorSettlementListDto::from)
                .toList();

        return new CreatorSettlementListResponse(data, hasNext, performanceId, status);
    }
}
