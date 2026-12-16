package com.yeogong.demo.performancenotice.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performancenotice.PerformanceNotice;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeItemDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.yeogong.demo.payment.entity.QOrder.order;
import static com.yeogong.demo.performancenotice.QPerformanceNotice.performanceNotice;

/**
 * 공연 공지 조회 쿼리. 모든 쿼리는 이미 있는 인덱스의 선두 컬럼을 그대로 조건으로 쓰도록 짰다.
 * <ul>
 *   <li>목록: performance_notice (performance_id, id) — 공연 id 등치 + id 역순 범위 스캔으로 정렬 없이 커서 페이징.
 *       id는 IDENTITY라 등록 순서와 같으므로 id 역순이 곧 최근 등록순이다.</li>
 *   <li>열람 권한: orders (member_id, order_id) — 회원 한 명의 주문만 읽고 공연·상태를 걸러 첫 행에서 멈춘다.</li>
 * </ul>
 */
@Repository
@RequiredArgsConstructor
public class PerformanceNoticeAdvanceRepository {

    private static final int PAGE_SIZE = 10;

    private final JPAQueryFactory queryFactory;

    /** 공연 공지 목록 — 최근 등록순 cursor 페이징. cursorId는 직전 페이지 마지막 공지 id. */
    @Transactional(readOnly = true)
    public PerformanceNoticeCursorResponse getList(Long performanceId, Long cursorId) {
        BooleanBuilder where = new BooleanBuilder()
                .and(performanceNotice.performance.id.eq(performanceId));
        if (cursorId != null) {
            where.and(performanceNotice.id.lt(cursorId));
        }

        List<PerformanceNotice> rows = queryFactory.selectFrom(performanceNotice)
                .where(where)
                .orderBy(performanceNotice.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = rows.size() > PAGE_SIZE;
        List<PerformanceNoticeItemDto> items = (hasNext ? rows.subList(0, PAGE_SIZE) : rows).stream()
                .map(PerformanceNoticeItemDto::from)
                .toList();
        return new PerformanceNoticeCursorResponse(items, hasNext);
    }

    /** 이 회원이 이 공연의 결제완료(SUCCESS) 주문을 하나라도 가지고 있는가 — 관객 열람 권한 판정. */
    @Transactional(readOnly = true)
    public boolean hasSuccessOrder(Long memberId, Long performanceId) {
        Integer found = queryFactory.selectOne()
                .from(order)
                .where(order.member.id.eq(memberId),
                        order.performance.id.eq(performanceId),
                        order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS))
                .fetchFirst();
        return found != null;
    }
}
