package com.yeogong.demo.admin.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.admin.dto.*;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.QGenreAssociation;
import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.QMember;
import com.yeogong.demo.payment.entity.QOrder;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.QPerformance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalTime;
import java.time.YearMonth;
import java.time.LocalDateTime;
import java.util.List;

import static com.yeogong.demo.member.domain.entity.QMember.member;
import static com.yeogong.demo.performance.QPerformance.performance;

@RequiredArgsConstructor
@Repository
public class AdminRepository {

    private final JPAQueryFactory jpaQueryFactory;

    public AdminPerformanceListResponse getPerformanceList(AdminPerformanceListRequest request) {
        BooleanBuilder builder = performanceFilter(request);

        List<Performance> performances = jpaQueryFactory
                .select(performance)
                .from(performance)
                // 창작자는 fetch join하지 않는다 — 탈퇴로 member row가 없으면 fetch join 결과가 null이 되어
                // 창작자 id까지 잃는다. LAZY 프록시로 두면 id는 남고 닉네임은 MemberFallback이 기본값 처리한다.
                .where(builder)
                .orderBy(performance.id.asc())
                .limit(11)
                .fetch();

        boolean hasNext = performances.size() > 10;
        List<AdminPerformanceListDto> list = (hasNext ? performances.subList(0, 10) : performances)
                .stream()
                .map(AdminPerformanceListDto::from)
                .toList();

        return new AdminPerformanceListResponse(list, hasNext,
                request.getGenre(), request.getRegion(), request.getDeleted(),
                request.getMemberId(), request.getTitle());
    }

    public AdminMemberListResponse getMemberList(AdminMemberListRequest request) {
        BooleanBuilder builder = memberFilter(request);

        List<AdminMemberListDto> list = jpaQueryFactory
                .select(Projections.constructor(AdminMemberListDto.class,
                        member.id,
                        member.nickName,
                        member.email,
                        member.memberType,
                        member.memberStatus,
                        member.loginType,
                        member.phoneNumber,
                        member.createDate,
                        member.lastLoginAt))
                .from(member)
                .where(builder)
                .orderBy(member.id.asc())
                .limit(11)
                .fetch();

        boolean hasNext = list.size() > 10;
        if (hasNext) list = list.subList(0, 10);

        return new AdminMemberListResponse(list, hasNext,
                request.getMemberType(), request.getMemberStatus(), request.getKeyword());
    }

    /**
     * 특정 회원(구매자 기준, 일반/창작자 공통)의 주문 목록을 커서 기반으로 조회한다.
     * 결제수단(order.paymentMethod)은 결제 확정 시점에 이미 저장된 값을 그대로 실어 보낸다 — 이
     * 컬럼이 생기기 전(과거) 주문은 값이 없어(null) null 그대로
     * 내려가며, {@code AdminOrderService}가 그 경우에 한해 PortOne 실시간 조회로 보충한다.
     */
    public AdminOrderListResponse getMemberOrderList(AdminOrderListRequest request) {
        QOrder order = QOrder.order;
        QMember buyer = new QMember("buyer");

        List<AdminOrderListDto> fetched = jpaQueryFactory
                .select(Projections.constructor(AdminOrderListDto.class,
                        order.orderId,
                        order.paymentKey,
                        order.paidAt,
                        order.paymentMethod,
                        // 예매자(실제 관람자) 정보 — 결제한 buyer(member) 본인과 다를 수 있다. 이 컬럼이
                        // 생기기 전(과거) 주문은 값이 없어(null) 결제한 회원 본인 정보로 대체한다
                        // (Order.resolveBuyerName() 등과 동일한 패턴).
                        order.buyerName.coalesce(buyer.name),
                        order.buyerEmail.coalesce(buyer.email),
                        order.buyerPhoneNumber.coalesce(buyer.phoneNumber)))
                .from(order)
                .leftJoin(order.member, buyer)
                .where(order.member.id.eq(request.getMemberId())
                        .and(order.orderId.gt(request.getCursorId())))
                .orderBy(order.orderId.asc())
                .limit(11)
                .fetch();

        boolean hasNext = fetched.size() > 10;
        List<AdminOrderListDto> page = hasNext ? fetched.subList(0, 10) : fetched;

        return new AdminOrderListResponse(page, hasNext);
    }
     /** 관리자 대시보드 요약 지표를 각각 별도 쿼리로 집계한다 — 서로 다른 엔티티(Order/Member/Performance)를
     * 대상으로 하는 독립적인 카운트/합계라 하나의 조인 쿼리로 묶을 이유가 없다.
     */
    public AdminDashboardResponse getDashboard() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime todayStart = now.toLocalDate().atStartOfDay();
        LocalDateTime todayEnd = todayStart.plusDays(1);

        QOrder order = QOrder.order;

        long todaySalesCount = jpaQueryFactory
                .select(order.count())
                .from(order)
                .where(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS)
                        .and(order.createDate.goe(todayStart))
                        .and(order.createDate.lt(todayEnd)))
                .fetchOne();

        BooleanBuilder revenueFilter = new BooleanBuilder();
        revenueFilter.or(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS)
                .and(order.paidAt.goe(todayStart)).and(order.paidAt.lt(todayEnd)));
        revenueFilter.or(order.ticketOrderStatus.eq(TicketOrderStatus.CANCEL)
                .and(order.cancelAt.goe(todayStart)).and(order.cancelAt.lt(todayEnd)));

        Long todayRevenue = jpaQueryFactory
                .select(order.paidAmount.sum())
                .from(order)
                .where(revenueFilter)
                .fetchOne();

        // 탈퇴(DELETED) 회원은 제외한 "현재 가입자 수" — 관객/창작자 유형별로 각각 집계한다.
        long activeAudienceCount = jpaQueryFactory
                .select(member.count())
                .from(member)
                .where(member.memberType.eq(MemberType.AUDIENCE)
                        .and(member.memberStatus.ne(MemberStatus.DELETED)))
                .fetchOne();

        long activeCreatorCount = jpaQueryFactory
                .select(member.count())
                .from(member)
                .where(member.memberType.eq(MemberType.CREATOR)
                        .and(member.memberStatus.ne(MemberStatus.DELETED)))
                .fetchOne();

        long pendingCreatorCount = jpaQueryFactory
                .select(member.count())
                .from(member)
                .where(member.memberType.eq(MemberType.CREATOR)
                        .and(member.memberStatus.eq(MemberStatus.PENDING)))
                .fetchOne();

        // 창작자가 등록한 공연만 센다(KOPIS 연동 공연은 이 플랫폼에서 판매하지 않으므로 통계에서 제외).
        // start_date~end_date 사이에 현재 시각이 있어야 "판매중"이고, end_date는 마지막 시즌 종료일로 비정규화되므로
        // 오픈런도 마지막 시즌까지 끝났으면 빠진다.
        BooleanExpression onSaleCondition = performance.kopisId.isNull()
                .and(performance.start_date.loe(now))
                .and(performance.end_date.goe(now));

        long onSalePerformanceCount = jpaQueryFactory
                .select(performance.count())
                .from(performance)
                .where(performance.deleted.isFalse().and(onSaleCondition))
                .fetchOne();

        return new AdminDashboardResponse(
                todaySalesCount,
                todayRevenue != null ? todayRevenue : 0L,
                activeAudienceCount,
                activeCreatorCount,
                pendingCreatorCount,
                onSalePerformanceCount
        );
    }

    /**
     * 월별 창작자·공연별 결제·취소 금액. 금액은 티켓 단가×수량으로 다시 계산하지 않고 주문에 확정·저장된 실제 금액을 쓴다
     * — {@code order.paidAmount}는 할인까지 반영된 실제 결제액, {@code order.cancelAmount}는 PortOne에 실제 환불된 금액이다.
     * <ul>
     *   <li>결제 금액: 그 달에 결제(paidAt)된 SUCCESS 주문의 paidAmount 합</li>
     *   <li>취소 금액: 그 달에 취소(cancelAt)된 CANCEL 주문의 cancelAmount(실제 환불액) 합</li>
     * </ul>
     * 금액이 주문 단위 값이라 ticket_pur_chase_log를 조인하지 않는다 — 조인하면 티켓 종류 수만큼 같은 주문 금액이
     * 중복 합산된다. 날짜 조건은 idx_orders_paid_at / idx_orders_cancel_at(부분 인덱스) 두 개를 BitmapOr로 탄다.
     */
    public List<AdminMonthlyRawDto> getMonthlyRevenue(int year, int month) {
        QOrder order = QOrder.order;
        QPerformance perf = new QPerformance("perf");
        QMember creator = new QMember("creator");

        LocalDateTime start = YearMonth.of(year, month).atDay(1).atStartOfDay();
        LocalDateTime end = YearMonth.of(year, month).atEndOfMonth().atTime(LocalTime.MAX);

        BooleanBuilder dateFilter = new BooleanBuilder();
        dateFilter.or(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS)
                .and(order.paidAt.between(start, end)));
        dateFilter.or(order.ticketOrderStatus.eq(TicketOrderStatus.CANCEL)
                .and(order.cancelAt.between(start, end)));

        NumberExpression<Long> paymentExpr = new CaseBuilder()
                .when(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS))
                .then(order.paidAmount.coalesce(0L))
                .otherwise(0L);

        NumberExpression<Long> cancelExpr = new CaseBuilder()
                .when(order.ticketOrderStatus.eq(TicketOrderStatus.CANCEL))
                .then(order.cancelAmount.coalesce(0L))
                .otherwise(0L);

        return jpaQueryFactory
                .select(Projections.constructor(AdminMonthlyRawDto.class,
                        perf.member.id,
                        creator.email,
                        creator.phoneNumber,
                        creator.nickName.coalesce(MemberFallback.WITHDRAWN_NICKNAME),
                        perf.id,
                        perf.title,
                        paymentExpr.sum(),
                        cancelExpr.sum()
                ))
                .from(order)
                .join(order.performance, perf)
                // 탈퇴한 창작자의 매출도 집계에서 빠지면 안 되므로 left join — member row가 없어도
                // perf.member_id 값으로 묶고 닉네임만 기본값으로 채운다(MemberFallback 참고).
                .leftJoin(perf.member, creator)
                .where(dateFilter.and(perf.member.id.isNotNull()))
                .groupBy(perf.member.id, creator.email, creator.phoneNumber, creator.nickName,
                        perf.id, perf.title)
                .fetch();
    }

    private BooleanBuilder performanceFilter(AdminPerformanceListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(performance.id.gt(request.getCursorId()));

        if (request.getTitle() != null) builder.and(performance.title.contains(request.getTitle()));

        if (request.getGenre() != null) {
            QGenreAssociation qAssoc = QGenreAssociation.genreAssociation;
            builder.and(JPAExpressions.selectOne()
                    .from(qAssoc)
                    .where(qAssoc.performance.eq(performance)
                            .and(qAssoc.genre.genreType.eq(request.getGenre())))
                    .exists());
        }
        if (request.getRegion() != null) builder.and(performance.region.eq(request.getRegion()));
        if (request.getDeleted() != null) builder.and(performance.deleted.eq(request.getDeleted()));
        if (request.getMemberId() != null) builder.and(performance.member.id.eq(request.getMemberId()));

        return builder;
    }

    private BooleanBuilder memberFilter(AdminMemberListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(member.id.gt(request.getCursorId()));

        if (request.getMemberType() != null) builder.and(member.memberType.eq(request.getMemberType()));
        if (request.getMemberStatus() != null) builder.and(member.memberStatus.eq(request.getMemberStatus()));
        if (request.getKeyword() != null && !request.getKeyword().isBlank())
            builder.and(member.email.contains(request.getKeyword())
                    .or(member.nickName.contains(request.getKeyword())));

        return builder;
    }
}
