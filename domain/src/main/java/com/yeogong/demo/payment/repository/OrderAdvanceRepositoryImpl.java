package com.yeogong.demo.payment.repository;

import java.util.function.Consumer;
import java.util.HashMap;
import jakarta.persistence.Query;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.EntityManager;
import com.querydsl.core.Tuple;
import com.querydsl.core.types.OrderSpecifier;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.DateTemplate;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.core.types.dsl.StringExpression;
import com.querydsl.core.types.dsl.StringPath;
import com.querydsl.jpa.JPAExpressions;
import com.yeogong.demo.admin.dto.AdminSessionOrderStatsDto;
import com.yeogong.demo.admin.dto.AdminSessionSeatStatsDto;
import com.yeogong.demo.creator.dto.DailyBookingTrendDto;
import com.yeogong.demo.creator.dto.SessionOccupancyDto;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryResponse;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryRowDto;
import com.yeogong.demo.creator.dto.CreatorReservationListResponse;
import com.yeogong.demo.creator.dto.CreatorReservationRowDto;
import com.yeogong.demo.creator.ReservationHistorySortOption;
import com.yeogong.demo.creator.dto.ReservationOrderAggDto;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.QGenreAssociation;
import com.yeogong.demo.genre.QGenreEntity;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.domain.entity.QMember;
import com.yeogong.demo.payment.dto.OrderBatchIds;
import com.yeogong.demo.payment.dto.OrderListDto;
import com.yeogong.demo.payment.dto.OrderListFilter;
import com.yeogong.demo.payment.dto.ResponseOrderDto;
import com.yeogong.demo.payment.dto.TicketInfoDtos;
import com.yeogong.demo.payment.entity.QOrder;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.QPerformance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.settlement.dto.SettlementOrderAggDto;
import com.yeogong.demo.performance.entity.QPerformanceSeason;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.entity.QTicketDate;
import com.yeogong.demo.ticket.entity.QTicketPurChaseLog;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.policy.AppliedDiscountNames;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.yeogong.demo.payment.entity.QOrder.*;
import static com.yeogong.demo.ticket.entity.QTicketPurChaseLog.*;

/**
 * Order 배치 전용 QueryDSL 레포지토리 구현체.
 *
 * <p>파티셔닝 단계에서 JDBC 대신 QueryDSL을 사용하여
 * PENDING 주문의 orderId MIN/MAX를 타입 안전하게 조회한다.</p>
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class OrderAdvanceRepositoryImpl implements OrderAdvanceRepository {

    // 주문 조회 응답에 시즌(seasonId/seasonNo)을 표기하려고 회차→시즌을 left join할 때 쓰는 별칭.
    private static final QTicketDate ORDER_TICKET_DATE = new QTicketDate("orderTicketDate");
    private static final QPerformanceSeason ORDER_SEASON = new QPerformanceSeason("orderSeason");

    private final JPAQueryFactory queryFactory;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * 수수료율(%) — 정산 생성({@code SettlementCreationService})과 같은 설정키를 읽어, 창작자 예매자 화면의
     * 예상 수수료·정산금액이 실제 정산 결과와 어긋나지 않게 한다.
     */
    @Value("${settlement.fee-rate:6.5}")
    private BigDecimal feeRate;

    /**
     * 배치 기준 시각 이전에 생성된 PENDING 주문의 orderId MIN/MAX를 반환한다.
     *
     * <pre>
     * SELECT MIN(o.orderId), MAX(o.orderId)
     * FROM   Order o
     * WHERE  o.ticketOrderStatus = 'PENDING'
     *   AND  o.createDate < :cutoff
     * </pre>
     */
    @Override
    public OrderBatchIds getMinMax(LocalDateTime cutoff) {
        QOrder order = QOrder.order;

        OrderBatchIds result = queryFactory
                .select(Projections.constructor(
                        OrderBatchIds.class,
                        order.orderId.min(),
                        order.orderId.max()
                ))
                .from(order)
                .where(
                        order.ticketOrderStatus.eq(TicketOrderStatus.PENDING)
                                .and(order.createDate.lt(cutoff))
                )
                .fetchOne();

        if (result == null) {
            return new OrderBatchIds(null, null);
        }

        log.debug("[PendingOrderBatch] 파티셔닝 대상 — minId={}, maxId={}, cutoff={}",
                result.getMinId(), result.getMaxId(), cutoff);

        return result;
    }

    public List<DailyBookingTrendDto> findDailyBookingTrend(Long performanceId, Long seasonId) {
        // CAST(... AS DATE) 네이티브 템플릿은 Hibernate가 java.sql.Date로 돌려주므로 LocalDate로 직접
        // 생성자 프로젝션하면 "argument type mismatch"(ClassCastException)가 난다 — java.sql.Date로 받아 변환한다.
        DateTemplate<java.sql.Date> date = Expressions.dateTemplate(
                java.sql.Date.class, "CAST({0} AS DATE)", order.paidAt);

        return queryFactory
                .select(date, order.orderId.count())
                .from(order)
                .where(order.performance.id.eq(performanceId)
                        .and(order.paidAt.isNotNull()), orderInSeason(seasonId))
                .groupBy(date)
                .orderBy(date.asc())
                .fetch()
                .stream()
                .map(row -> new DailyBookingTrendDto(row.get(date).toLocalDate(), row.get(1, Long.class)))
                .toList();
    }

    /** 시즌 구분 없이 공연 전체를 집계한다(seasonId=null). */
    public List<DailyBookingTrendDto> findDailyBookingTrend(Long performanceId) {
        return findDailyBookingTrend(performanceId, null);
    }

    /**
     * 결제된 주문을 "관람일 - 결제일" 일수(D-Day)별로 센다. 반환값은 D-Day → 주문 수(음수 포함, 거르는 건 호출 측).
     *
     * <p>DB에서 GROUP BY로 집계해 D-Day 개수만큼만 돌려준다 — 예전에는 주문마다 (관람일, 결제일) 한 행씩 전부 가져와
     * 자바에서 셌으므로 주문 수에 비례해 전송량과 힙 사용량이 늘었다. 일수 차이는 네이티브 SQL로 구한다: QueryDSL/HQL에
     * "CAST(a AS DATE) - CAST(b AS DATE)"를 넘기면 Hibernate 6가 date - date를 나노초 duration으로 바꿔 써서
     * INTEGER 캐스팅 때 "integer out of range"가 났다. PostgreSQL의 date - date는 그대로 정수 일수다
     * (자바 ChronoUnit.DAYS.between(결제일, 관람일)과 같은 값).</p>
     */
    public Map<Integer, Long> countPaidOrdersByDday(Long performanceId, Long seasonId) {
        String sql = """
                SELECT CAST(o.enable_date AS DATE) - CAST(o.paid_at AS DATE) AS dday, COUNT(*) AS cnt
                FROM orders o
                """
                + (seasonId == null ? "" : "JOIN ticket_date td ON td.id = o.ticket_date_id\n")
                + """
                WHERE o.performance_id = :performanceId
                  AND o.paid_at IS NOT NULL
                  AND o.enable_date IS NOT NULL
                """
                + (seasonId == null ? "" : "  AND td.season_id = :seasonId\n")
                + "GROUP BY dday";
        Query query = entityManager.createNativeQuery(sql).setParameter("performanceId", performanceId);
        if (seasonId != null) {
            query.setParameter("seasonId", seasonId);
        }
        Map<Integer, Long> counts = new HashMap<>();
        for (Object row : query.getResultList()) {
            Object[] cols = (Object[]) row;
            counts.put(((Number) cols[0]).intValue(), ((Number) cols[1]).longValue());
        }
        return counts;
    }

    /** 시즌 구분 없이 공연 전체를 집계한다(seasonId=null). */
    public Map<Integer, Long> countPaidOrdersByDday(Long performanceId) {
        return countPaidOrdersByDday(performanceId, null);
    }

    public ResponseOrderDto getOrderList(Member member, Long cursorId, OrderListFilter filter) {
        QPerformance perf = new QPerformance("perf");

        List<OrderListDto> fetched = queryFactory.select(Projections.constructor(OrderListDto.class,
                        order.orderId,
                        order.paymentKey,
                        order.enableDate,
                        order.createDate,
                        order.ticketOrderStatus,
                        order.appliedDiscountType,
                        order.appliedDiscountValue,
                        order.discountAmount.coalesce(0L),
                        // 실제 결제 확정액 — 단가×수량에 할인을 다시 계산하지 않고 주문에 저장된 금액을 그대로 쓴다
                        // (취소돼도 paidAmount+cancelAmount 합은 원래 결제액으로 보존된다, Order#getOriginalPaidAmount).
                        order.paidAmount.coalesce(0L).add(order.cancelAmount.coalesce(0L)),
                        // 최종 환불 금액 — 취소 시 결제사에 실제 요청한 금액이 저장돼 있어 그대로 내려준다.
                        order.cancelAmount.coalesce(0L),
                        perf.id,
                        perf.title,
                        perf.posterUrl,
                        perf.venue_name,
                        // 이 컬럼이 생기기 전(과거) 주문은 값이 없어(null) 결제한 member 본인 정보로 대체한다
                        // (Order.resolveBuyerName() 등과 동일한 패턴 — member가 이미 호출자 인자로 있어 DB에서 바로 coalesce).
                        // buyerBirthDate만 예외 — member는 생년월일을 year/month/day로 나눠 저장해 DB에서
                        // 바로 합칠 수 없다(discountAmount처럼 목록 조회는 coalesce(0)만 적용하는 것과 같은
                        // 트레이드오프 — 정확한 보정이 필요하면 Order.resolveBuyerBirthDate() 단건 조회를 쓴다).
                        coalesceBuyerField(order.buyerName, member.getName()),
                        order.buyerBirthDate,
                        coalesceBuyerField(order.buyerEmail, member.getEmail()),
                        coalesceBuyerField(order.buyerPhoneNumber, member.getPhoneNumber()),
                        ORDER_SEASON.id,
                        ORDER_SEASON.seasonNo
                ))
                .from(order)
                .join(order.performance, perf)
                // 회차가 속한 시즌(표기용) — 회차·시즌이 없는 주문도 빠지면 안 되므로 left join.
                .leftJoin(order.ticketDate, ORDER_TICKET_DATE)
                .leftJoin(ORDER_TICKET_DATE.season, ORDER_SEASON)
                .where(order.member.eq(member)
                        .and(order.orderId.gt(cursorId))
                        .and(orderListFilterCondition(filter)))
                .orderBy(order.orderId.asc())
                .limit(11)
                .fetch();

        boolean hasNext = fetched.size() == 11;
        List<OrderListDto> page = hasNext ? fetched.subList(0, 10) : fetched;

        if (!page.isEmpty()) {
            List<Long> ids = page.stream().map(OrderListDto::getOrderId).toList();

            List<TicketInfoDtos> ticketInfoDtos = queryFactory.select(Projections.constructor(TicketInfoDtos.class,
                            order.orderId,
                            ticketPurChaseLog.unitPrice,
                            ticketPurChaseLog.ticketType,
                            ticketPurChaseLog.originalCount,
                            ticketPurChaseLog.appliedDiscountType,
                            ticketPurChaseLog.appliedDiscountValue,
                            ticketPurChaseLog.appliedDiscountName,
                            ticketPurChaseLog.discountAmount
                    ))
                    .from(ticketPurChaseLog)
                    .join(order).on(ticketPurChaseLog.order.eq(order))
                    .where(order.orderId.in(ids))
                    // 주문 단위 할인명을 이 순서대로 이어 붙인다 — 구매 요청에 담긴 순서(로그 id)로 고정한다.
                    .orderBy(ticketPurChaseLog.id.asc())
                    .fetch();

            Map<Long, OrderListDto> orderMap = page.stream()
                    .collect(Collectors.toMap(OrderListDto::getOrderId, dto -> dto));

            ticketInfoDtos.forEach(ti -> {
                OrderListDto orderDto = orderMap.get(ti.getOrderId());
                if (orderDto != null) orderDto.addTicketInfo(ti);
            });

        }

        return new ResponseOrderDto(page, hasNext);
    }

    /**
     * paymentId(= order.paymentKey)와 소유 회원으로 주문 단건을 조회한다 — 다른 회원의 주문을 paymentId로
     * 추측 조회하지 못하도록 WHERE에 member 조건을 함께 건다({@link #getOrderList}와 동일한 소유권 원칙).
     */
    public Optional<OrderListDto> getOrderByPaymentId(Member member, String paymentId) {
        QPerformance perf = new QPerformance("perf");

        OrderListDto dto = queryFactory.select(Projections.constructor(OrderListDto.class,
                        order.orderId,
                        order.paymentKey,
                        order.enableDate,
                        order.createDate,
                        order.ticketOrderStatus,
                        order.appliedDiscountType,
                        order.appliedDiscountValue,
                        order.discountAmount.coalesce(0L),
                        // 실제 결제 확정액 — 단가×수량에 할인을 다시 계산하지 않고 주문에 저장된 금액을 그대로 쓴다
                        // (취소돼도 paidAmount+cancelAmount 합은 원래 결제액으로 보존된다, Order#getOriginalPaidAmount).
                        order.paidAmount.coalesce(0L).add(order.cancelAmount.coalesce(0L)),
                        // 최종 환불 금액 — 취소 시 결제사에 실제 요청한 금액이 저장돼 있어 그대로 내려준다.
                        order.cancelAmount.coalesce(0L),
                        perf.id,
                        perf.title,
                        perf.posterUrl,
                        perf.venue_name,
                        coalesceBuyerField(order.buyerName, member.getName()),
                        order.buyerBirthDate,
                        coalesceBuyerField(order.buyerEmail, member.getEmail()),
                        coalesceBuyerField(order.buyerPhoneNumber, member.getPhoneNumber()),
                        ORDER_SEASON.id,
                        ORDER_SEASON.seasonNo
                ))
                .from(order)
                .join(order.performance, perf)
                // 회차가 속한 시즌(표기용) — 회차·시즌이 없는 주문도 빠지면 안 되므로 left join.
                .leftJoin(order.ticketDate, ORDER_TICKET_DATE)
                .leftJoin(ORDER_TICKET_DATE.season, ORDER_SEASON)
                .where(order.paymentKey.eq(paymentId)
                        .and(order.member.eq(member)))
                .fetchOne();

        if (dto == null) return Optional.empty();

        List<TicketInfoDtos> ticketInfoDtos = queryFactory.select(Projections.constructor(TicketInfoDtos.class,
                        order.orderId,
                        ticketPurChaseLog.unitPrice,
                        ticketPurChaseLog.ticketType,
                        ticketPurChaseLog.originalCount,
                        ticketPurChaseLog.appliedDiscountType,
                        ticketPurChaseLog.appliedDiscountValue,
                        ticketPurChaseLog.appliedDiscountName,
                        ticketPurChaseLog.discountAmount
                ))
                .from(ticketPurChaseLog)
                .join(order).on(ticketPurChaseLog.order.eq(order))
                .where(order.orderId.eq(dto.getOrderId()))
                .orderBy(ticketPurChaseLog.id.asc())
                .fetch();

        ticketInfoDtos.forEach(dto::addTicketInfo);

        return Optional.of(dto);
    }

    /**
     * order의 예매자 컬럼을 member 값으로 coalesce한다 — member 값이 null(본인인증 전 등)이면
     * QueryDSL의 {@code coalesce(String)}가 null을 SQL 상수로 감싸려다 NPE를 던지므로, 그 경우엔
     * coalesce 없이 원본 컬럼(order 값)만 그대로 쓴다.
     */
    private StringExpression coalesceBuyerField(StringPath buyerColumn, String memberValue) {
        return memberValue != null ? buyerColumn.coalesce(memberValue) : buyerColumn;
    }

    /**
     * 예매 내역 조회 기준을 WHERE 조건으로 변환한다 — 결제 상태 하나로만 나눈다.
     * 원래 SUCCESS는 UPCOMING(공연 시작 전)/PAST(공연 시작 후)로 다시 나뉘어 있었으나, 그 구분의
     * 도입 이유가 기록돼 있지 않아 사용자 요청으로 제거했다({@link OrderListFilter} 참고).
     */
    private BooleanExpression orderListFilterCondition(OrderListFilter filter) {
        return switch (filter) {
            case SUCCESS -> order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS);
            // 결제대기(PENDING)·결제 실패(FAIL) 주문은 사용자에게 보여줄 필요가 없어 목록에서 뺀다.
            case CANCEL -> order.ticketOrderStatus.eq(TicketOrderStatus.CANCEL);
            // 기존 클라이언트가 보내도 400이 나지 않도록 값은 남겨 두고, 항상 빈 목록을 돌려준다.
            case PENDING -> order.orderId.isNull(); // PK라 항상 거짓 — 빈 결과
        };
    }

    /**
     * 회차(enableDate)별로 {@code order.paidAmount}/{@code order.cancelAmount}를 합산한다.
     * SUCCESS/CANCEL을 WHERE에서 필터만 하고 GROUP BY는 enableDate 하나로 통일했다 — 취소된 주문은
     * paidAmount가 이미 환불된 만큼 줄어들어 있어서(전액환불이면 0), 상태별로 나눠 합산하지 않아도
     * paidAmount 합계는 자연히 "현재 유효한 결제분"만 남는다. 상태별로 쪼개던 이전 방식은 DB 결과를
     * 다시 자바에서 묶는 불필요한 단계를 만들었을 뿐이라 없앴다.
     *
     * paidAmount는 주문 생성 시 할인까지 반영해 기록된 최종 금액이라, ticket_purchase_log의 unitPrice*count를
     * 다시 합산해 할인율을 재계산하지 않는다 — 재계산 로직은 FIXED 할인에 수량(count)을 곱하지 않아
     * 실제 결제 금액과 어긋나는 문제가 있었다.
     */
    public List<ReservationOrderAggDto> getOrderAggsForSummary(Long performanceId, Long ticketDateId) {
        QOrder order = QOrder.order;

        return queryFactory
                .select(Projections.constructor(ReservationOrderAggDto.class,
                        order.enableDate,
                        order.paidAmount.sum(),
                        order.cancelAmount.sum(),
                        order.discountAmount.coalesce(0L).sum(),
                        Expressions.constant(feeRate)
                ))
                .from(order)
                .where(
                        order.ticketDate.id.eq(ticketDateId)
                                .and(order.performance.id.eq(performanceId))
                                .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL))
                )
                .groupBy(order.enableDate)
                .fetch();
    }

    /**
     * 정산 자동 배치용 — 회차 여러 건({@code ticketDateIds})의 주문을 (공연, 회차 id) 단위로 그룹 집계한다. 같은 공연에
     * 같은 일시 회차가 여럿일 수 있어 회차 일시가 아니라 회차 id로 묶는다. 회차가 지났는지·정산 전인지·KOPIS가 아닌지는
     * 배치의 회차 선택 조건(SettlementBatchConfig)이 이미 걸렀다. 청크의 회차를 IN 한 번으로 묶어 회차마다 쿼리를 따로
     * 날리지 않는다. 판매가 없는 회차는 결과에 행이 없다.
     * 회차 일시는 주문 스냅샷(order.enable_date)이 아니라 회차의 현재 값을 쓴다 — 구매 뒤 회차 일시가 바뀌면 한 회차의
     * 주문 스냅샷이 서로 달라, 스냅샷으로 묶으면 한 회차가 여러 행으로 쪼개져 유니크 키와 충돌한다. 회차 삭제 여부는
     * 배치 선택 조건과 같이 보지 않는다(삭제된 회차도 팔린 금액은 정산한다).
     * 이미 정산된 회차를 따로 빼지 않는 이유: 정산 row 생성과 회차 정산 완료 표시(settled_at)가 같은 청크 트랜잭션이라,
     * 정산 row가 있는 회차는 항상 settled_at도 채워져 있어 애초에 선택되지 않는다. 동시 실행 같은 예외 상황의 중복은
     * settlement의 (performance_id, ticket_date_id) 유니크 제약이 막는다.
     */
    public List<SettlementOrderAggDto> getSettlementCandidatesForTicketDates(List<Long> ticketDateIds) {
        QOrder order = QOrder.order;
        QTicketDate ticketDate = QTicketDate.ticketDate;

        return queryFactory
                .select(Projections.constructor(SettlementOrderAggDto.class,
                        order.performance.id,
                        ticketDate.id,
                        ticketDate.enableDate,
                        order.paidAmount.sum(),
                        order.cancelAmount.sum()
                ))
                .from(order)
                .join(order.ticketDate, ticketDate)
                .where(
                        ticketDate.id.in(ticketDateIds)
                                .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL))
                )
                .groupBy(order.performance.id, ticketDate.id, ticketDate.enableDate)
                .fetch();
    }

    /**
     * paymentAmount(할인가/결제금액)는 {@code order.paidAmount}+{@code order.cancelAmount}로 재구성한다.
     * {@link #getOrderAggsForSummary}와 동일한 이유 — unitPrice*count 합에 할인율을 재적용하면 실제
     * 결제 금액과 어긋난다. 티켓 수량(count)만 ticket_purchase_log에서 집계하고, 금액은 order에 확정된
     * paidAmount/cancelAmount를 그대로 쓴다. ticketDateId로 이미 공연이 특정되므로 performance/creator
     * 조인은 하지 않는다 — 예매번호는 orderId 대신 실제 결제 식별자인 paymentKey(PortOne 결제 ID)를 쓴다.
     */
    public List<CreatorReservationDto> getReservationsByTicketDate(Long performanceId, Long ticketDateId) {
        return fetchReservations(ticketDateReservationCondition(performanceId, ticketDateId));
    }

    /**
     * 공연 단위 CSV 반출. 기존 {@link #getReservationsByTicketDate}(회차 단건 고정)와
     * 달리 회차를 좁히지 않는 게 기본값이고, {@code fromDate}/{@code toDate}(회차 enableDate 기준
     * range)를 넘기면 그 범위의 회차만 반출한다 — 오픈런처럼 누적 회차가 많은 공연에서 "회차 범위"를
     * 선택해 다운로드하는 용도. 둘 다 null이면 공연 전체 회차를 반출한다.
     */
    public List<CreatorReservationDto> getReservationsByPerformance(Long performanceId,
                                                                     LocalDateTime fromDate, LocalDateTime toDate) {
        return fetchReservations(performanceReservationCondition(performanceId, fromDate, toDate));
    }

    /**
     * CSV 반출용 — {@link #getReservationsByTicketDate}와 같은 행을 주문 {@code chunkSize}건씩 나눠 {@code sink}로 넘긴다.
     * 전체 결과를 한 리스트로 들고 있지 않으므로 힙 사용량이 주문 수가 아니라 묶음 크기에 묶인다.
     */
    public void forEachReservationChunkByTicketDate(Long performanceId, Long ticketDateId, int chunkSize,
                                                    Consumer<List<CreatorReservationDto>> sink) {
        forEachReservationChunk(ticketDateReservationCondition(performanceId, ticketDateId), chunkSize, sink);
    }

    /** CSV 반출용 — {@link #getReservationsByPerformance}와 같은 행을 주문 {@code chunkSize}건씩 나눠 넘긴다. */
    public void forEachReservationChunkByPerformance(Long performanceId, LocalDateTime fromDate, LocalDateTime toDate,
                                                     int chunkSize, Consumer<List<CreatorReservationDto>> sink) {
        forEachReservationChunk(performanceReservationCondition(performanceId, fromDate, toDate), chunkSize, sink);
    }

    private BooleanExpression ticketDateReservationCondition(Long performanceId, Long ticketDateId) {
        return order.ticketDate.id.eq(ticketDateId)
                .and(order.performance.id.eq(performanceId))
                .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL));
    }

    private BooleanExpression performanceReservationCondition(Long performanceId,
                                                              LocalDateTime fromDate, LocalDateTime toDate) {
        BooleanExpression condition = order.performance.id.eq(performanceId)
                .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL));
        if (fromDate != null && toDate != null) {
            condition = condition.and(order.enableDate.between(fromDate, toDate));
        } else if (fromDate != null) {
            condition = condition.and(order.enableDate.goe(fromDate));
        } else if (toDate != null) {
            condition = condition.and(order.enableDate.loe(toDate));
        }
        return condition;
    }

    /**
     * 주문 id 키셋으로 이어 읽는다 — "마지막으로 읽은 주문 id보다 큰 것"을 주문 id 순으로 {@code chunkSize}건씩.
     * 예전에는 대상 주문 id를 전부 먼저 읽고 1,000개씩 {@code IN (...)}으로 다시 조회했는데, 파라미터 1,000개짜리 목록에서는
     * 플래너가 해시 조인을 골라 묶음마다 ticket_pur_chase_log 테이블 전체를 읽었다(로컬 주문 10만 건 기준 CSV 1건 6.5초,
     * 다른 공연의 로그가 쌓일수록 같이 느려짐). 범위 조건 + ORDER BY + LIMIT이면 주문을 id 순으로 읽으며 로그 인덱스로 짝을
     * 찾고 필요한 만큼만 읽고 멈춘다. 로그 쪽에도 같은 하한을 따로 건다 — Postgres는 부등호 조건을 조인 반대편으로 옮겨 주지
     * 않아서, 없으면 병합 조인이 페이지마다 로그 인덱스를 처음부터 다시 훑는다. 트랜잭션 밖에서 부르면 쿼리마다 커넥션을
     * 잡았다 놓으므로, 묶음 사이에 응답을 쓰는 동안 커넥션을 붙잡지 않는다.
     */
    private void forEachReservationChunk(BooleanExpression condition, int chunkSize,
                                         Consumer<List<CreatorReservationDto>> sink) {
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;
        Long lastOrderId = null;
        while (true) {
            BooleanExpression page = lastOrderId == null ? condition
                    : condition.and(order.orderId.gt(lastOrderId)).and(log.order.orderId.gt(lastOrderId));
            List<Tuple> rows = reservationRows(page, chunkSize);
            if (rows.isEmpty()) {
                return;
            }
            sink.accept(toReservationDtos(rows, condition));
            if (rows.size() < chunkSize) {
                return;
            }
            lastOrderId = rows.get(rows.size() - 1).get(0, Long.class);
        }
    }

    private List<CreatorReservationDto> fetchReservations(BooleanExpression condition) {
        return toReservationDtos(reservationRows(condition, null), condition);
    }

    // 할인 조회도 IN 목록 대신 rows의 주문 id 범위로 좁힌다 — 이유는 forEachReservationChunk와 같다.
    private List<CreatorReservationDto> toReservationDtos(List<Tuple> rows, BooleanExpression condition) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Long firstOrderId = rows.get(0).get(0, Long.class);
        Long lastOrderId = rows.get(rows.size() - 1).get(0, Long.class);
        Map<Long, String> discountSummaries = findDiscountSummaries(
                condition.and(ticketPurChaseLog.order.orderId.between(firstOrderId, lastOrderId)));
        return rows.stream().map(row -> {
            CreatorReservationDto dto = toReservationDto(row);
            dto.assignDiscountSummary(discountSummaries.get(row.get(0, Long.class)));
            return dto;
        }).toList();
    }

    /**
     * 주문 id별 "할인명+매수" 문자열. 할인이 없는 주문은 키가 없다. 취소하면 count가 0이 되므로 매수는
     * originalCount로 세고, 할인 순서는 구매 요청에 담긴 순서(로그 id)를 따른다.
     */
    private Map<Long, String> findDiscountSummaries(BooleanExpression condition) {
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;
        QOrder order = QOrder.order;
        return queryFactory
                .select(order.orderId, log.appliedDiscountType, log.appliedDiscountValue, log.appliedDiscountName,
                        log.originalCount.coalesce(0L))
                .from(log)
                .join(log.order, order)
                .where(condition, log.appliedDiscountName.isNotNull())
                .orderBy(log.id.asc())
                .fetch().stream()
                .collect(Collectors.groupingBy(t -> t.get(0, Long.class), Collectors.collectingAndThen(
                        Collectors.mapping(OrderAdvanceRepositoryImpl::toDiscountedTickets, Collectors.toList()),
                        tickets -> AppliedDiscountNames.joinWithCount(tickets.stream()))));
    }

    private static AppliedDiscountNames.DiscountedTickets toDiscountedTickets(Tuple t) {
        return new AppliedDiscountNames.DiscountedTickets(
                new AppliedDiscountNames.AppliedDiscount(
                        t.get(1, DiscountType.class), t.get(2, String.class), t.get(3, String.class)),
                t.get(4, Long.class));
    }

    // reservationRows의 select 순서(0번이 주문 id, 키셋 커서용)를 그대로 따른다.
    private CreatorReservationDto toReservationDto(Tuple t) {
        return new CreatorReservationDto(
                t.get(1, String.class), t.get(2, String.class), t.get(3, String.class),
                t.get(4, LocalDateTime.class), t.get(5, Long.class),
                t.get(6, Long.class), t.get(7, Long.class), t.get(8, Long.class),
                t.get(9, LocalDateTime.class), t.get(10, TicketOrderStatus.class),
                feeRate);
    }

    // 예매자 명단 한 행 = 주문 하나. 주문 id 순으로 정렬해, 묶음으로 나눠 읽어도 전체 순서가 한 번에 읽을 때와 같게 한다.
    // limit이 null이면 전부 읽는다.
    private List<Tuple> reservationRows(BooleanExpression condition, Integer limit) {
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;
        QOrder order = QOrder.order;
        QMember reserveMember = new QMember("reserveMember");

        JPAQuery<Tuple> query = queryFactory
                .select(order.orderId,
                        order.paymentKey,
                        reserveMember.email.coalesce(order.buyerEmail),
                        reserveMember.phoneNumber.coalesce(order.buyerPhoneNumber),
                        order.enableDate,
                        log.originalCount.sum(),
                        order.paidAmount,
                        order.cancelAmount,
                        order.discountAmount,
                        order.createDate,
                        order.ticketOrderStatus)
                .from(log)
                .join(log.order, order)
                // 탈퇴로 member row가 하드 삭제된 예매자도 명단에서 빠지면 안 되므로 left join — 이 파일의 예매자
                // 조회 4곳 모두 같은 이유로 left join이고, 회원 값이 없으면 주문의 예매자 컬럼, 그것도 없으면
                // 기본값(MemberFallback)으로 채운다.
                .leftJoin(order.member, reserveMember)
                .where(condition)
                .groupBy(order.orderId, reserveMember.id, reserveMember.email, reserveMember.phoneNumber,
                        order.buyerEmail, order.buyerPhoneNumber, order.paymentKey, order.enableDate,
                        order.paidAmount, order.cancelAmount,
                        order.discountAmount, order.createDate, order.ticketOrderStatus)
                .orderBy(order.orderId.asc());
        if (limit != null) {
            query.limit(limit);
        }
        return query.fetch();
    }

    /**
     * 창작자 예매자 리스트 화면 전용 — 주문(orderId) 하나당 한 행, 커서(orderId) 기반 페이지네이션.
     * {@code ticketDateId}가 주어지면 해당 회차 하나로 좁히고(회차별 간략 리스트 — 티켓 수령 체크용),
     * null이면 공연 전체 회차의 예매+취소 내역을 반환한다(창작자 전체 내역 화면).
     * SUCCESS/CANCEL 상태만 대상으로 한다 — PENDING은 아직 결제가 끝나지 않은 주문이라 예매자 명단에 노출할
     * 필요가 없다.
     */
    public CreatorReservationListResponse getReservationRows(Long performanceId, Long ticketDateId, Long cursorId,
                                                              Boolean ticketReceived) {
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;
        QOrder order = QOrder.order;
        QPerformance perf = new QPerformance("perf");

        BooleanExpression condition = order.performance.id.eq(performanceId)
                .and(order.orderId.gt(cursorId))
                .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL));
        if (ticketDateId != null) {
            condition = condition.and(order.ticketDate.id.eq(ticketDateId));
        }
        // 수령/미수령을 서버에서 걸러준다. 기존엔 앱이 전체를 받아 ticketReceived로
        // 직접 나눴는데, 커서 페이지네이션과 섞이면 한 페이지가 필터링 후 비어 보이는 문제가 있었다.
        if (ticketReceived != null) {
            // 수령/미수령은 결제완료(SUCCESS) 티켓에만 의미가 있다 — 취소 주문은 수령 처리 대상이 아니라
            // (Order.markTicketReceived가 SUCCESS만 허용) 미수령 탭에 섞여 나오지 않게 한다.
            condition = condition.and(order.ticketReceived.eq(ticketReceived))
                    .and(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS));
        }

        List<CreatorReservationRowDto> fetched = queryFactory
                .select(Projections.constructor(CreatorReservationRowDto.class,
                        order.orderId,
                        perf.id,
                        perf.title,
                        perf.venue_name,
                        order.enableDate,
                        order.buyerName,
                        order.buyerPhoneNumber,
                        log.originalCount.sum(),
                        order.appliedDiscountType,
                        order.appliedDiscountValue,
                        order.discountAmount.coalesce(0L),
                        order.ticketOrderStatus,
                        order.ticketReceived,
                        ORDER_SEASON.id,
                        ORDER_SEASON.seasonNo
                ))
                .from(log)
                .join(log.order, order)
                .join(order.performance, perf)
                // 회차가 속한 시즌(표기용) — 회차·시즌이 없는 주문도 빠지면 안 되므로 left join.
                .leftJoin(order.ticketDate, ORDER_TICKET_DATE)
                .leftJoin(ORDER_TICKET_DATE.season, ORDER_SEASON)
                .where(condition)
                .groupBy(order.orderId, perf.id, perf.title, perf.venue_name, order.enableDate,
                        ORDER_SEASON.id, ORDER_SEASON.seasonNo,
                        order.buyerName, order.buyerPhoneNumber,
                        order.appliedDiscountType,
                        order.appliedDiscountValue, order.discountAmount, order.ticketOrderStatus, order.ticketReceived)
                .orderBy(order.orderId.asc())
                .limit(11)
                .fetch();

        boolean hasNext = fetched.size() > 10;
        List<CreatorReservationRowDto> page = hasNext ? fetched.subList(0, 10) : fetched;

        if (!page.isEmpty()) {
            Map<Long, String> discountSummaries = findDiscountSummaries(
                    order.orderId.in(page.stream().map(CreatorReservationRowDto::getOrderId).toList()));
            page.forEach(row -> row.assignDiscountSummary(discountSummaries.get(row.getOrderId())));
        }

        return new CreatorReservationListResponse(page, hasNext, ticketDateId, ticketReceived);
    }

    /**
     * 창작자 전체 예매자 통합 목록 전용. 위 {@link #getReservationRows}
     * 는 항상 공연 하나(performanceId)로 좁혀서 조회하는데, 이 메서드는 그 대신 창작자(creatorId)
     * 기준으로 그 창작자가 등록한 모든 공연에 걸친 예매+취소 내역을 한 목록으로 합쳐서 보여준다.
     * performanceId를 선택적으로 더 넘기면 여러 공연 중 하나로 좁혀볼 수도 있다 — 단, 넘긴
     * performanceId가 이 창작자 소유가 아니면(creatorId 조건과 AND로 묶여 있어) 자연히 빈 목록이
     * 반환된다. 별도의 소유권 검증({@code @IsWriter})이 필요 없는 이유이기도 하다.
     *
     * <p>cursorId를 orderId가 아니라 offset(건너뛴 개수)으로 받는다(추가 지시 2번, 사용자 확인 결과
     * 이 화면 — "이번에 추가된 전체 예매내역 조회" — 이 필드 확장·정렬·페이지네이션 변경의 대상이다.
     * 처음엔 {@link #getReservationRows}가 쓰이는 공연별 화면에 잘못 적용했다가 이 메서드로 옮겼다).
     * 정렬 기준(sort)이 항상 orderId 순서와 일치하지는 않아서(공연일 기준 정렬), orderId를 커서로
     * 쓰면 페이지를 넘길 때 항목이 중복되거나 빠질 수 있기 때문이다 — offset 기반이면 어떤 정렬이든
     * 항상 정확하다.</p>
     */
    public CreatorReservationHistoryResponse getReservationHistoryRowsForCreator(
            Long creatorId, Long performanceId, Long offset, Boolean ticketReceived,
            ReservationHistorySortOption sort) {
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;
        QOrder order = QOrder.order;
        QPerformance perf = new QPerformance("perf");

        BooleanExpression condition = perf.member.id.eq(creatorId)
                .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL));
        if (performanceId != null) {
            condition = condition.and(perf.id.eq(performanceId));
        }
        if (ticketReceived != null) {
            // getReservationRows와 같은 이유로 수령 여부 필터는 SUCCESS 티켓만 대상으로 한다.
            condition = condition.and(order.ticketReceived.eq(ticketReceived))
                    .and(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS));
        }

        ReservationHistorySortOption resolvedSort = sort != null ? sort : ReservationHistorySortOption.BOOKING_DATE_ASC;
        // 예매자 이름은 결제 회원 이름과 섞지 않고 주문에 기재된 buyerName 하나만 쓴다 — 정렬도 같은 컬럼 기준.
        // buyer_name 컬럼 추가(075) 전의 과거 주문은 값이 없어 맨 뒤로 보낸다.
        OrderSpecifier<?>[] orderSpecifiers = switch (resolvedSort) {
            case BUYER_NAME_ASC -> new OrderSpecifier<?>[]{order.buyerName.asc().nullsLast(), order.orderId.asc()};
            case PERFORMANCE_DATE_ASC -> new OrderSpecifier<?>[]{order.enableDate.asc(), order.orderId.asc()};
            case PERFORMANCE_DATE_DESC -> new OrderSpecifier<?>[]{order.enableDate.desc(), order.orderId.asc()};
            case BOOKING_DATE_DESC -> new OrderSpecifier<?>[]{order.orderId.desc()};
            case BOOKING_DATE_ASC -> new OrderSpecifier<?>[]{order.orderId.asc()};
        };

        long safeOffset = offset != null && offset > 0 ? offset : 0L;

        List<CreatorReservationHistoryRowDto> fetched = queryFactory
                .select(Projections.constructor(CreatorReservationHistoryRowDto.class,
                        order.orderId,
                        perf.id,
                        perf.title,
                        perf.posterUrl,
                        perf.venue_name,
                        order.enableDate,
                        order.ticketOrderStatus,
                        order.buyerName,
                        log.originalCount.sum(),
                        order.buyerPhoneNumber,
                        order.paymentMethod,
                        ORDER_SEASON.id,
                        ORDER_SEASON.seasonNo
                ))
                .from(log)
                .join(log.order, order)
                .join(order.performance, perf)
                // 회차가 속한 시즌(표기용) — 회차·시즌이 없는 주문도 빠지면 안 되므로 left join.
                .leftJoin(order.ticketDate, ORDER_TICKET_DATE)
                .leftJoin(ORDER_TICKET_DATE.season, ORDER_SEASON)
                .where(condition)
                .groupBy(order.orderId, perf.id, perf.title, perf.posterUrl, perf.venue_name, order.enableDate,
                        ORDER_SEASON.id, ORDER_SEASON.seasonNo,
                        order.ticketOrderStatus, order.buyerName, order.buyerPhoneNumber, order.paymentMethod)
                .orderBy(orderSpecifiers)
                .offset(safeOffset)
                .limit(11)
                .fetch();

        boolean hasNext = fetched.size() > 10;
        List<CreatorReservationHistoryRowDto> page = hasNext ? fetched.subList(0, 10) : fetched;
        Long nextCursorId = hasNext ? safeOffset + 10 : null;

        assignGenresToReservationHistoryRows(page);

        return new CreatorReservationHistoryResponse(
                page, hasNext, nextCursorId, resolvedSort, ticketReceived, performanceId);
    }

    /**
     * 공연 하나에 장르가 최대 5개까지 붙을 수 있어, 메인 집계 쿼리(log.count.sum()
     * 등)에 장르를 그대로 join하면 fan-out으로 카운트가 깨진다 — {@link #getOrderList}의 TicketInfo
     * 2차 쿼리 조립과 같은 이유·같은 패턴으로 페이지 안 performanceId만 모아 별도로 한 번 더 조회해 채운다.
     */
    private void assignGenresToReservationHistoryRows(List<CreatorReservationHistoryRowDto> page) {
        if (page.isEmpty()) return;

        List<Long> performanceIds = page.stream()
                .map(CreatorReservationHistoryRowDto::getPerformanceId)
                .distinct()
                .toList();

        QGenreAssociation ga = new QGenreAssociation("ga");
        QGenreEntity ge = new QGenreEntity("ge");
        List<Tuple> genreRows = queryFactory
                .select(ga.performance.id, ge.genreType)
                .from(ga)
                .join(ga.genre, ge)
                .where(ga.performance.id.in(performanceIds))
                .fetch();

        Map<Long, List<GenreType>> genresByPerformanceId = genreRows.stream()
                .collect(Collectors.groupingBy(
                        t -> t.get(ga.performance.id),
                        Collectors.mapping(t -> t.get(ge.genreType), Collectors.toList())));

        page.forEach(row -> row.assignGenres(genresByPerformanceId.get(row.getPerformanceId())));
    }

    /**
     * 회차별 예매 현황 — enableDate 오름차순.
     * 판매량은 순수 "판매" 실적만 보여줘야 하므로 SUCCESS로 확정된 주문의 티켓 수량만 합산한다 —
     * PENDING(결제 대기중이라 재고만 선점한 상태)·CANCEL·FAIL 주문은 제외된다.
     * (재고 카운터인 {@link TicketDate#getAmountLeft()}는 PENDING 생성 시점에 이미 차감되므로 이 용도로는 쓰지 않는다.)
     */
    public List<SessionOccupancyDto> getSessionOccupancy(Long performanceId, Long seasonId) {
        QTicketDate td = QTicketDate.ticketDate;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        QPerformance perf = new QPerformance("perf");

        return queryFactory
                .select(Projections.constructor(SessionOccupancyDto.class,
                        td.id,
                        td.enableDate,
                        season.amount,
                        JPAExpressions
                                .select(ticketPurChaseLog.count.sum().coalesce(0L))
                                .from(ticketPurChaseLog)
                                .join(ticketPurChaseLog.order, order)
                                .where(order.ticketDate.eq(td)
                                        .and(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS)))))
                .from(td)
                .join(td.season, season)
                .join(season.performance, perf)
                .where(perf.id.eq(performanceId).and(perf.deleted.isFalse()), ticketDateInSeason(td, seasonId))
                .orderBy(td.enableDate.asc())
                .fetch();
    }

    /** 시즌 구분 없이 공연 전체를 집계한다(seasonId=null). */
    public List<SessionOccupancyDto> getSessionOccupancy(Long performanceId) {
        return getSessionOccupancy(performanceId, null);
    }

    /**
     * 관리자 공연 통계 — 회차(ticketDate)별 예매/취소 건수와 매출을 한 번에 집계한다.
     * {@link #getSessionOccupancy}(정원/판매량)와 {@link #getOrderAggsForSummary}(회차 하나의 금액 합계)를
     * "공연 전체 회차"로 합친 버전이라고 보면 된다 — 관리자 통계는 회차를 하나씩 지정해 호출할 필요가
     * 없어야 하므로 여기서는 ticketDateId로 좁히지 않는다.
     *
     * <p>order를 LEFT JOIN 하는 이유: 주문이 하나도 없는 회차(개설만 되고 아직 예매가 없는 경우)도
     * 목록에서 누락되지 않고 0건으로 나와야 하기 때문이다. paidAmount 합계는 {@link ReservationOrderAggDto}와
     * 동일한 근거로 SUCCESS/CANCEL을 상태별로 나누지 않고 그대로 합산한다 — 취소된 주문은 paidAmount가
     * 이미 환불된 만큼 줄어들어 있다.</p>
     *
     * <p>매수(좌석) 집계는 {@link #getSessionSeatStatistics}가 별도로 담당한다 — ticket_purchase_log를
     * 여기 같이 조인하면 주문 하나가 티켓 타입별로 여러 log 행을 가질 수 있어 order 레벨 집계(건수·매출)가
     * fan-out으로 중복 합산된다.</p>
     */
    public List<AdminSessionOrderStatsDto> getSessionStatistics(Long performanceId, Long seasonId) {
        QTicketDate td = QTicketDate.ticketDate;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        QPerformance perf = new QPerformance("perf");
        QOrder order = QOrder.order;

        NumberExpression<Long> reservationCountExpr = new CaseBuilder()
                .when(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS)).then(1L)
                .otherwise(0L)
                .sum();
        NumberExpression<Long> cancelCountExpr = new CaseBuilder()
                .when(order.ticketOrderStatus.eq(TicketOrderStatus.CANCEL)).then(1L)
                .otherwise(0L)
                .sum();

        return queryFactory
                .select(Projections.constructor(AdminSessionOrderStatsDto.class,
                        td.id,
                        td.enableDate,
                        season.amount,
                        reservationCountExpr,
                        cancelCountExpr,
                        order.paidAmount.sum()
                ))
                .from(td)
                .join(td.season, season)
                .join(season.performance, perf)
                .leftJoin(order).on(order.ticketDate.eq(td)
                        .and(order.ticketOrderStatus.in(TicketOrderStatus.SUCCESS, TicketOrderStatus.CANCEL)))
                .where(perf.id.eq(performanceId).and(perf.deleted.isFalse()), ticketDateInSeason(td, seasonId))
                .groupBy(td.id, td.enableDate, season.amount)
                .orderBy(td.enableDate.asc())
                .fetch();
    }

    /** 시즌 구분 없이 공연 전체를 집계한다(seasonId=null). */
    public List<AdminSessionOrderStatsDto> getSessionStatistics(Long performanceId) {
        return getSessionStatistics(performanceId, null);
    }

    /**
     * 관리자 공연 통계 — 회차(ticketDate)별 매수(좌석) 집계. {@link #getSessionStatistics}와 분리한 이유는
     * 그쪽 클래스 주석 참고. ticket_purchase_log를 조인해 매수(log.count)를 직접 합산하므로, 주문 하나가
     * 티켓 타입별로 여러 log 행을 갖는 fan-out이 있어도 log 레벨 필드(count) 합산 자체는 정확하다 —
     * order 레벨 필드(paidAmount, 건수)를 같이 합산하지 않기 때문이다.
     *
     * <p>totalSoldSeats는 SUCCESS 상태 주문만, currentReservationSeats는 PENDING(결제 대기 포함)+SUCCESS
     * 상태 주문을 합산한다 — PENDING도 결제 완료 전이지만 재고를 이미 점유하고 있는 상태다
     * ({@code TicketDate.deductAmountLeft}가 예매 시작 시점에 호출됨, docs/TICKET_PURCHASE_FLOW_DEV.md
     * 참고).</p>
     */
    public List<AdminSessionSeatStatsDto> getSessionSeatStatistics(Long performanceId, Long seasonId) {
        QTicketDate td = QTicketDate.ticketDate;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        QPerformance perf = new QPerformance("perf");
        QOrder order = QOrder.order;
        QTicketPurChaseLog log = QTicketPurChaseLog.ticketPurChaseLog;

        NumberExpression<Long> totalSoldSeatsExpr = new CaseBuilder()
                .when(order.ticketOrderStatus.eq(TicketOrderStatus.SUCCESS)).then(log.count)
                .otherwise(0L)
                .sum();
        NumberExpression<Long> currentReservationSeatsExpr = new CaseBuilder()
                .when(order.ticketOrderStatus.in(TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS)).then(log.count)
                .otherwise(0L)
                .sum();

        return queryFactory
                .select(Projections.constructor(AdminSessionSeatStatsDto.class,
                        td.id,
                        totalSoldSeatsExpr,
                        currentReservationSeatsExpr
                ))
                .from(td)
                .join(td.season, season)
                .join(season.performance, perf)
                .leftJoin(order).on(order.ticketDate.eq(td)
                        .and(order.ticketOrderStatus.in(TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS)))
                .leftJoin(log).on(log.order.eq(order))
                .where(perf.id.eq(performanceId).and(perf.deleted.isFalse()), ticketDateInSeason(td, seasonId))
                .groupBy(td.id)
                .fetch();
    }

    /** 시즌 구분 없이 공연 전체를 집계한다(seasonId=null). */
    public List<AdminSessionSeatStatsDto> getSessionSeatStatistics(Long performanceId) {
        return getSessionSeatStatistics(performanceId, null);
    }

    /** 단일 공연 예매율(%) — DB에서 전체 capacity/sold 합산 후 계산 */
    public double getOccupancyRate(Long performanceId, Long seasonId) {
        QTicketDate td = QTicketDate.ticketDate;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        QPerformance perf = new QPerformance("perf");

        Tuple result = queryFactory
                .select(season.amount.sum(),
                        season.amount.subtract(td.amountLeft).sum())
                .from(td)
                .join(td.season, season)
                .join(season.performance, perf)
                .where(perf.id.eq(performanceId).and(perf.deleted.isFalse()), ticketDateInSeason(td, seasonId))
                .fetchOne();

        if (result == null) return 0.0;
        Long cap  = result.get(0, Long.class);
        Long sold = result.get(1, Long.class);
        return (cap != null && cap > 0) ? (sold != null ? sold : 0L) * 100.0 / cap : 0.0;
    }

    /** 시즌 구분 없이 공연 전체를 집계한다(seasonId=null). */
    public double getOccupancyRate(Long performanceId) {
        return getOccupancyRate(performanceId, null);
    }

    /**
     * 동일 장르 + 지역 공연 ID 목록 조회(excludeId 제외, 삭제되지 않은 창작자 공연 — KOPIS 제외). 사용자 확인 결과 —
     * 비교 대상(peer) 그룹핑은 Area(정밀한 시/도)가 아니라 Region(필터/그룹핑용) 기준으로 찾는다 —
     * Area 그대로 비교하면 비교군이 너무 좁아질 수 있어(예: 부산 공연은 부산끼리만 비교), Region이
     * 원래 의도한 "그룹핑" 역할에 더 맞는다.
     */
    public List<Long> getPeerPerformanceIds(List<GenreType> genreTypes, Region region, Long excludeId) {
        QGenreAssociation ga = new QGenreAssociation("ga");
        QGenreEntity ge = new QGenreEntity("ge");
        QPerformance p = new QPerformance("p");

        return queryFactory
                .select(p.id)
                .from(ga)
                .join(ga.genre, ge)
                .join(ga.performance, p)
                .where(ge.genreType.in(genreTypes)
                        .and(p.region.eq(region))
                        .and(p.deleted.isFalse())
                        .and(p.kopisId.isNull())   // KOPIS 연동 공연은 판매 데이터가 없어 비교군에서 뺀다
                        .and(p.id.ne(excludeId))
                        .and(ga.performance.isNotNull()))
                .distinct()
                .fetch();
    }

    /**
     * 피어 공연들의 평균 예매율(%).
     * DB에서 performanceId별 GroupBy로 공연별 capacity/sold를 집계하고,
     * 각 공연 예매율의 평균을 반환.
     */
    public double getAvgOccupancyRate(List<Long> performanceIds) {
        QTicketDate td = QTicketDate.ticketDate;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        QPerformance perf = new QPerformance("perf");

        List<Tuple> perPerf = queryFactory
                .select(season.amount.sum(),
                        season.amount.subtract(td.amountLeft).sum())
                .from(td)
                .join(td.season, season)
                .join(season.performance, perf)
                .where(perf.id.in(performanceIds).and(perf.deleted.isFalse()))
                .groupBy(perf.id)
                .fetch();

        return perPerf.stream()
                .mapToDouble(t -> {
                    Long cap  = t.get(0, Long.class);
                    Long sold = t.get(1, Long.class);
                    return (cap != null && cap > 0) ? (sold != null ? sold : 0L) * 100.0 / cap : 0.0;
                })
                .average()
                .orElse(0.0);
    }

    /**
     * 시즌들의 평균 예매율(%) — 시즌별 capacity/sold를 집계해 시즌 예매율을 구한 뒤 산술 평균한다.
     * 대시보드 벤치마크가 비교군 공연마다 대표 시즌 하나씩을 넘겨, 내 예매율(선택 시즌)과 같은 단위로 비교한다.
     */
    public double getAvgOccupancyRateBySeasons(List<Long> seasonIds) {
        if (seasonIds.isEmpty()) return 0.0;
        QTicketDate td = QTicketDate.ticketDate;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        QPerformance perf = new QPerformance("perf");

        List<Tuple> perSeason = queryFactory
                .select(season.amount.sum(),
                        season.amount.subtract(td.amountLeft).sum())
                .from(td)
                .join(td.season, season)
                .join(season.performance, perf)
                .where(td.season.id.in(seasonIds).and(perf.deleted.isFalse()).and(td.deleted.isFalse()))
                .groupBy(td.season.id)
                .fetch();

        return perSeason.stream()
                .mapToDouble(t -> {
                    Long cap  = t.get(0, Long.class);
                    Long sold = t.get(1, Long.class);
                    return (cap != null && cap > 0) ? (sold != null ? sold : 0L) * 100.0 / cap : 0.0;
                })
                .average()
                .orElse(0.0);
    }

    // 시즌 단위 통계 필터 — seasonId가 null이면 조건을 붙이지 않는다(where 가변 인자는 null을 무시한다).
    private BooleanExpression orderInSeason(Long seasonId) {
        return seasonId == null ? null : order.ticketDate.season.id.eq(seasonId);
    }

    // 회차 기반 통계는 soft-delete된 회차(공연 삭제·탈퇴 정리)를 빼고, seasonId가 있으면 그 시즌 회차만 본다.
    private static BooleanExpression ticketDateInSeason(QTicketDate td, Long seasonId) {
        BooleanExpression active = td.deleted.isFalse();
        return seasonId == null ? active : active.and(td.season.id.eq(seasonId));
    }
}
