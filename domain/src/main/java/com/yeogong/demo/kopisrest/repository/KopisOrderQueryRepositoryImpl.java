package com.yeogong.demo.kopisrest.repository;

import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.kopisrest.dto.IdRange;
import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.payment.entity.QOrder;
import com.yeogong.demo.performance.QPerformance;
import com.yeogong.demo.ticket.entity.QTicketPurChaseLog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class KopisOrderQueryRepositoryImpl implements KopisOrderQueryRepository {

    private final JPAQueryFactory queryFactory;

    @Override
    public IdRange getOrderIdRange(LocalDateTime from, LocalDateTime to) {
        QOrder order = QOrder.order;

        IdRange result = queryFactory
                .select(Projections.constructor(IdRange.class, order.orderId.min(), order.orderId.max()))
                .from(order)
                .where(eventInRange(order, from, to)
                        .and(sendTargetPerformance(order.performance)))
                .fetchOne();

        return result != null ? result : new IdRange(null, null);
    }

    /**
     * 삭제(soft delete)된 공연도 범위에 포함한다 — 삭제 전에 일어난 결제/취소도 실제로 발생한
     * 거래라 ticketList(삭제 여부를 안 봄)와 집계가 같은 대상을 봐야 KOPIS 1021 검증에 안 걸린다.
     */
    @Override
    public IdRange getPerformanceIdRange() {
        QPerformance perf = QPerformance.performance;

        IdRange result = queryFactory
                .select(Projections.constructor(IdRange.class, perf.id.min(), perf.id.max()))
                .from(perf)
                .fetchOne();

        return result != null ? result : new IdRange(null, null);
    }

    /**
     * 공연·회차별 예매/취소 집계 — ticket_date를 조인하지 않고 주문 자신의 컬럼(performance_id,
     * ticket_date_id, enable_date 스냅샷)으로 묶는다. ticketList 추출(Reader SQL, KopisTicketItemMapper)이
     * 보는 컬럼과 같은 것을 써야 두 쪽이 언제나 같은 주문 집합을 집계해 KOPIS 1021 검증에 안 걸린다
     * (회차 테이블을 거쳐 공연을 찾던 예전 방식은 회차 쪽 구조가 바뀌면 ticketList와 어긋날 수 있었다).
     * 같은 날 결제와 취소가 모두 일어난 주문은 아래 CASE가 행마다 따로 판정해 양쪽 집계에 모두 들어간다.
     */
    @Override
    public List<OrderAggregateRow> getAggregates(Long minPerformanceId, Long maxPerformanceId,
                                                   LocalDateTime from, LocalDateTime to) {
        QPerformance perf = QPerformance.performance;
        QOrder order = QOrder.order;

        BooleanExpression paidInRange = order.paidAt.goe(from).and(order.paidAt.lt(to));
        BooleanExpression cancelInRange = order.cancelAt.goe(from).and(order.cancelAt.lt(to));

        // 매수는 "주문 건수"가 아니라 "티켓 장수"다(ticketList가 티켓 1매 = 1행이므로 집계도 같은
        // 단위라야 KOPIS 1021 검증에 안 걸린다). TicketPurChaseLog.count는 취소 시 0으로 리셋되므로
        // (재고 복원), 취소돼도 바뀌지 않는 originalCount를 상관 서브쿼리로 합산한다 — order를 직접
        // join하면 구매 로그 행 수만큼 order.paidAmount 등 주문 단위 금액이 중복 합산되므로 join 대신
        // 서브쿼리를 쓴다.
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;

        // Expressions.asNumber(subquery)는 SubQueryExpression에서 타입을 못 뽑아내 getType()이
        // Object로 떨어지는 querydsl-core의 알려진 제약(ExtractorVisitor가 SubQueryExpression을
        // 추출 대상에서 제외)이 있다 — CASE 안에서 NumberExpression<Long>으로 쓰려면 타입을
        // 명시적으로 지정하는 numberTemplate로 감싸야 한다.
        NumberExpression<Long> ntssViewingCo = new CaseBuilder()
                .when(paidInRange)
                .then(Expressions.numberTemplate(Long.class, "({0})",
                        JPAExpressions.select(log.originalCount.sum()).from(log).where(log.order.eq(order))))
                .otherwise(0L)
                .sum();
        NumberExpression<Long> canclViewingCo = new CaseBuilder()
                .when(cancelInRange)
                .then(Expressions.numberTemplate(Long.class, "({0})",
                        JPAExpressions.select(log.originalCount.sum()).from(log).where(log.order.eq(order))))
                .otherwise(0L)
                .sum();
        // 결제 시점 금액(할인 적용 후 확정액)은 취소 여부와 무관하게 paidAmount+cancelAmount로 복원된다
        // (Order#getOriginalPaidAmount 참고).
        NumberExpression<Long> ntssSmAmount = new CaseBuilder()
                .when(paidInRange).then(order.paidAmount.add(order.cancelAmount))
                .otherwise(0L)
                .sum();
        NumberExpression<Long> canclSmAmount = new CaseBuilder()
                .when(cancelInRange).then(order.paidAmount.add(order.cancelAmount)) // 운영정책상 취소결제금액 = 예매금액
                .otherwise(0L)
                .sum();

        return queryFactory
                .select(Projections.constructor(OrderAggregateRow.class,
                        perf.id, perf.title, perf.venue_name, order.ticketDate.id, order.enableDate,
                        ntssViewingCo, canclViewingCo, ntssSmAmount, canclSmAmount))
                .from(order)
                .join(order.performance, perf)
                .where(
                        // 삭제된 공연도 포함 — getPerformanceIdRange 주석 참고
                        perf.id.between(minPerformanceId, maxPerformanceId)
                                .and(sendTargetPerformance(perf))
                                .and(paidInRange.or(cancelInRange))
                )
                .groupBy(order.ticketDate.id, order.enableDate, perf.id, perf.title, perf.venue_name)
                .fetch();
    }

    /**
     * 전송 대상 공연 — 창작자가 KOPIS 전송을 켠 공연만, KOPIS에서 받아온 공연(kopisId 있음)은 제외한다.
     * ticketList 추출 Reader SQL(KopisDailyBatchConfig.ticketExtractQueryProvider)의 EXISTS 절과 같은
     * 조건이어야 ticketList와 집계가 어긋나지 않는다.
     */
    private BooleanExpression sendTargetPerformance(QPerformance perf) {
        return perf.kopisSendEnabled.isTrue().and(perf.kopisId.isNull());
    }

    /** ticketList 추출 대상과 동일한 조건 — SUCCESS/CANCEL 상태와 무관하게 paidAt/cancelAt이 구간에 속하면 대상이다. */
    private BooleanExpression eventInRange(QOrder order, LocalDateTime from, LocalDateTime to) {
        return order.paidAt.goe(from).and(order.paidAt.lt(to))
                .or(order.cancelAt.goe(from).and(order.cancelAt.lt(to)));
    }
}
