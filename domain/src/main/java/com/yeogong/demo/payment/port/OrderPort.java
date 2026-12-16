package com.yeogong.demo.payment.port;

import java.util.function.Consumer;
import java.util.Map;
import com.yeogong.demo.admin.dto.AdminSessionOrderStatsDto;
import com.yeogong.demo.admin.dto.AdminSessionSeatStatsDto;
import com.yeogong.demo.creator.ReservationHistorySortOption;
import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryResponse;
import com.yeogong.demo.creator.dto.CreatorReservationListResponse;
import com.yeogong.demo.creator.dto.DailyBookingTrendDto;
import com.yeogong.demo.creator.dto.ReservationOrderAggDto;
import com.yeogong.demo.creator.dto.SessionOccupancyDto;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.dto.OrderListDto;
import com.yeogong.demo.payment.dto.OrderListFilter;
import com.yeogong.demo.payment.dto.ResponseOrderDto;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderMemberSnapshot;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.settlement.dto.SettlementOrderAggDto;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** payment 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.payment.adapter.OrderPersistenceAdapter}가 맡는다. */
public interface OrderPort {

    boolean existsByOrderIdAndMemberWithdrawn(Long orderId, MemberStatus deleted);

    boolean existsByOrderIdAndMember_Id(Long orderId, Long memberId);

    boolean existsByPaymentKeyAndMember_Id(String paymentKey, Long memberId);

    boolean existsByPerformance_IdAndPaidAtIsNotNull(Long performanceId);

    Optional<Order> findById(Long id);

    Optional<Order> findByIdWithMember(Long orderId);

    Optional<Order> findByOrderIdAndTicketOrderStatus(Long orderId, TicketOrderStatus status);

    Optional<LocalDateTime> findLastEnableDateByCreatorId(Long creatorId, TicketOrderStatus status, LocalDateTime fromDate);

    Optional<LocalDateTime> findLastEnableDateByMemberId(Long memberId, TicketOrderStatus status, LocalDateTime fromDate);

    Optional<Long> findOrderIdByPaymentKey(String paymentKey);

    Optional<String> findPaymentKeyByOrderId(Long orderId);

    Order save(Order entity);

    int updateStatusIfCurrent(Long orderId, TicketOrderStatus from, TicketOrderStatus to);

    List<DailyBookingTrendDto> findDailyBookingTrend(Long performanceId);

    /** seasonId가 있으면 그 시즌 회차만, null이면 공연 전체를 집계한다. */
    List<DailyBookingTrendDto> findDailyBookingTrend(Long performanceId, Long seasonId);

    /** 결제된 주문 수를 D-Day(관람일 - 결제일 일수)별로 센다. 음수(관람일 이후 결제)도 그대로 담는다. */
    Map<Integer, Long> countPaidOrdersByDday(Long performanceId);

    /** seasonId가 있으면 그 시즌 회차만, null이면 공연 전체를 집계한다. */
    Map<Integer, Long> countPaidOrdersByDday(Long performanceId, Long seasonId);

    double getAvgOccupancyRate(List<Long> performanceIds);

    double getAvgOccupancyRateBySeasons(List<Long> seasonIds);

    double getOccupancyRate(Long performanceId);

    /** seasonId가 있으면 그 시즌 회차만, null이면 공연 전체를 집계한다. */
    double getOccupancyRate(Long performanceId, Long seasonId);

    List<ReservationOrderAggDto> getOrderAggsForSummary(Long performanceId, Long ticketDateId);

    Optional<OrderListDto> getOrderByPaymentId(Member member, String paymentId);

    ResponseOrderDto getOrderList(Member member, Long cursorId, OrderListFilter filter);

    List<Long> getPeerPerformanceIds(List<GenreType> genreTypes, Region region, Long excludeId);

    CreatorReservationHistoryResponse getReservationHistoryRowsForCreator(Long creatorId, Long performanceId, Long offset, Boolean ticketReceived, ReservationHistorySortOption sort);

    CreatorReservationListResponse getReservationRows(Long performanceId, Long ticketDateId, Long cursorId, Boolean ticketReceived);

    List<CreatorReservationDto> getReservationsByPerformance(Long performanceId, LocalDateTime fromDate, LocalDateTime toDate);

    List<CreatorReservationDto> getReservationsByTicketDate(Long performanceId, Long ticketDateId);

    /** CSV 반출용 — 회차 예매자 행을 주문 chunkSize건씩 나눠 sink로 넘긴다(전체를 한 리스트로 들지 않는다). */
    void forEachReservationChunkByTicketDate(Long performanceId, Long ticketDateId, int chunkSize,
                                             Consumer<List<CreatorReservationDto>> sink);

    /** CSV 반출용 — 공연(회차 일시 범위) 예매자 행을 주문 chunkSize건씩 나눠 sink로 넘긴다. */
    void forEachReservationChunkByPerformance(Long performanceId, LocalDateTime fromDate, LocalDateTime toDate,
                                              int chunkSize, Consumer<List<CreatorReservationDto>> sink);

    List<SessionOccupancyDto> getSessionOccupancy(Long performanceId);

    /** seasonId가 있으면 그 시즌 회차만, null이면 공연 전체를 집계한다. */
    List<SessionOccupancyDto> getSessionOccupancy(Long performanceId, Long seasonId);

    List<AdminSessionSeatStatsDto> getSessionSeatStatistics(Long performanceId);

    /** seasonId가 있으면 그 시즌 회차만, null이면 공연 전체를 집계한다. */
    List<AdminSessionSeatStatsDto> getSessionSeatStatistics(Long performanceId, Long seasonId);

    List<AdminSessionOrderStatsDto> getSessionStatistics(Long performanceId);

    /** seasonId가 있으면 그 시즌 회차만, null이면 공연 전체를 집계한다. */
    List<AdminSessionOrderStatsDto> getSessionStatistics(Long performanceId, Long seasonId);

    OrderMemberSnapshot save(OrderMemberSnapshot entity);

    /** 정산 배치용 — 회차들의 성공·취소 주문을 (공연, 회차 id)로 그룹 집계한다. 판매가 없는 회차는 행이 없다. */
    List<SettlementOrderAggDto> getSettlementCandidatesForTicketDates(List<Long> ticketDateIds);
}
