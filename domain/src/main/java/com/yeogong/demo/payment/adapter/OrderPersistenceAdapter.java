package com.yeogong.demo.payment.adapter;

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
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.repository.OrderAdvanceRepositoryImpl;
import com.yeogong.demo.payment.repository.OrderMemberSnapshotRepository;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.settlement.dto.SettlementOrderAggDto;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link OrderPort}의 JPA/QueryDSL 구현 — {@link OrderRepository}, {@link OrderAdvanceRepositoryImpl}, {@link OrderMemberSnapshotRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class OrderPersistenceAdapter implements OrderPort {

    private final OrderRepository orderRepository;
    private final OrderAdvanceRepositoryImpl orderAdvanceRepositoryImpl;
    private final OrderMemberSnapshotRepository orderMemberSnapshotRepository;

    @Override
    public boolean existsByOrderIdAndMemberWithdrawn(Long orderId, MemberStatus deleted) {
        return orderRepository.existsByOrderIdAndMemberWithdrawn(orderId, deleted);
    }

    @Override
    public boolean existsByOrderIdAndMember_Id(Long orderId, Long memberId) {
        return orderRepository.existsByOrderIdAndMember_Id(orderId, memberId);
    }

    @Override
    public boolean existsByPaymentKeyAndMember_Id(String paymentKey, Long memberId) {
        return orderRepository.existsByPaymentKeyAndMember_Id(paymentKey, memberId);
    }

    @Override
    public boolean existsByPerformance_IdAndPaidAtIsNotNull(Long performanceId) {
        return orderRepository.existsByPerformance_IdAndPaidAtIsNotNull(performanceId);
    }

    @Override
    public Optional<Order> findById(Long id) {
        return orderRepository.findById(id);
    }

    @Override
    public Optional<Order> findByIdWithMember(Long orderId) {
        return orderRepository.findByIdWithMember(orderId);
    }

    @Override
    public Optional<Order> findByOrderIdAndTicketOrderStatus(Long orderId, TicketOrderStatus status) {
        return orderRepository.findByOrderIdAndTicketOrderStatus(orderId, status);
    }

    @Override
    public Optional<LocalDateTime> findLastEnableDateByCreatorId(Long creatorId, TicketOrderStatus status, LocalDateTime fromDate) {
        return orderRepository.findLastEnableDateByCreatorId(creatorId, status, fromDate);
    }

    @Override
    public Optional<LocalDateTime> findLastEnableDateByMemberId(Long memberId, TicketOrderStatus status, LocalDateTime fromDate) {
        return orderRepository.findLastEnableDateByMemberId(memberId, status, fromDate);
    }

    @Override
    public Optional<Long> findOrderIdByPaymentKey(String paymentKey) {
        return orderRepository.findOrderIdByPaymentKey(paymentKey);
    }

    @Override
    public Optional<String> findPaymentKeyByOrderId(Long orderId) {
        return orderRepository.findPaymentKeyByOrderId(orderId);
    }

    @Override
    public Order save(Order entity) {
        return orderRepository.save(entity);
    }

    @Override
    public int updateStatusIfCurrent(Long orderId, TicketOrderStatus from, TicketOrderStatus to) {
        return orderRepository.updateStatusIfCurrent(orderId, from, to);
    }

    @Override
    public List<DailyBookingTrendDto> findDailyBookingTrend(Long performanceId) {
        return orderAdvanceRepositoryImpl.findDailyBookingTrend(performanceId);
    }

    @Override
    public List<DailyBookingTrendDto> findDailyBookingTrend(Long performanceId, Long seasonId) {
        return orderAdvanceRepositoryImpl.findDailyBookingTrend(performanceId, seasonId);
    }

    @Override
    public Map<Integer, Long> countPaidOrdersByDday(Long performanceId) {
        return orderAdvanceRepositoryImpl.countPaidOrdersByDday(performanceId);
    }

    @Override
    public Map<Integer, Long> countPaidOrdersByDday(Long performanceId, Long seasonId) {
        return orderAdvanceRepositoryImpl.countPaidOrdersByDday(performanceId, seasonId);
    }

    @Override
    public double getAvgOccupancyRate(List<Long> performanceIds) {
        return orderAdvanceRepositoryImpl.getAvgOccupancyRate(performanceIds);
    }

    @Override
    public double getAvgOccupancyRateBySeasons(List<Long> seasonIds) {
        return orderAdvanceRepositoryImpl.getAvgOccupancyRateBySeasons(seasonIds);
    }

    @Override
    public double getOccupancyRate(Long performanceId) {
        return orderAdvanceRepositoryImpl.getOccupancyRate(performanceId);
    }

    @Override
    public double getOccupancyRate(Long performanceId, Long seasonId) {
        return orderAdvanceRepositoryImpl.getOccupancyRate(performanceId, seasonId);
    }

    @Override
    public List<ReservationOrderAggDto> getOrderAggsForSummary(Long performanceId, Long ticketDateId) {
        return orderAdvanceRepositoryImpl.getOrderAggsForSummary(performanceId, ticketDateId);
    }

    @Override
    public Optional<OrderListDto> getOrderByPaymentId(Member member, String paymentId) {
        return orderAdvanceRepositoryImpl.getOrderByPaymentId(member, paymentId);
    }

    @Override
    public ResponseOrderDto getOrderList(Member member, Long cursorId, OrderListFilter filter) {
        return orderAdvanceRepositoryImpl.getOrderList(member, cursorId, filter);
    }

    @Override
    public List<Long> getPeerPerformanceIds(List<GenreType> genreTypes, Region region, Long excludeId) {
        return orderAdvanceRepositoryImpl.getPeerPerformanceIds(genreTypes, region, excludeId);
    }

    @Override
    public CreatorReservationHistoryResponse getReservationHistoryRowsForCreator(Long creatorId, Long performanceId, Long offset, Boolean ticketReceived, ReservationHistorySortOption sort) {
        return orderAdvanceRepositoryImpl.getReservationHistoryRowsForCreator(creatorId, performanceId, offset, ticketReceived, sort);
    }

    @Override
    public CreatorReservationListResponse getReservationRows(Long performanceId, Long ticketDateId, Long cursorId, Boolean ticketReceived) {
        return orderAdvanceRepositoryImpl.getReservationRows(performanceId, ticketDateId, cursorId, ticketReceived);
    }

    @Override
    public List<CreatorReservationDto> getReservationsByPerformance(Long performanceId, LocalDateTime fromDate, LocalDateTime toDate) {
        return orderAdvanceRepositoryImpl.getReservationsByPerformance(performanceId, fromDate, toDate);
    }

    @Override
    public List<CreatorReservationDto> getReservationsByTicketDate(Long performanceId, Long ticketDateId) {
        return orderAdvanceRepositoryImpl.getReservationsByTicketDate(performanceId, ticketDateId);
    }

    @Override
    public void forEachReservationChunkByTicketDate(Long performanceId, Long ticketDateId, int chunkSize,
                                                    Consumer<List<CreatorReservationDto>> sink) {
        orderAdvanceRepositoryImpl.forEachReservationChunkByTicketDate(performanceId, ticketDateId, chunkSize, sink);
    }

    @Override
    public void forEachReservationChunkByPerformance(Long performanceId, LocalDateTime fromDate, LocalDateTime toDate,
                                                     int chunkSize, Consumer<List<CreatorReservationDto>> sink) {
        orderAdvanceRepositoryImpl.forEachReservationChunkByPerformance(
                performanceId, fromDate, toDate, chunkSize, sink);
    }

    @Override
    public List<SessionOccupancyDto> getSessionOccupancy(Long performanceId) {
        return orderAdvanceRepositoryImpl.getSessionOccupancy(performanceId);
    }

    @Override
    public List<SessionOccupancyDto> getSessionOccupancy(Long performanceId, Long seasonId) {
        return orderAdvanceRepositoryImpl.getSessionOccupancy(performanceId, seasonId);
    }

    @Override
    public List<AdminSessionSeatStatsDto> getSessionSeatStatistics(Long performanceId) {
        return orderAdvanceRepositoryImpl.getSessionSeatStatistics(performanceId);
    }

    @Override
    public List<AdminSessionSeatStatsDto> getSessionSeatStatistics(Long performanceId, Long seasonId) {
        return orderAdvanceRepositoryImpl.getSessionSeatStatistics(performanceId, seasonId);
    }

    @Override
    public List<AdminSessionOrderStatsDto> getSessionStatistics(Long performanceId) {
        return orderAdvanceRepositoryImpl.getSessionStatistics(performanceId);
    }

    @Override
    public List<AdminSessionOrderStatsDto> getSessionStatistics(Long performanceId, Long seasonId) {
        return orderAdvanceRepositoryImpl.getSessionStatistics(performanceId, seasonId);
    }

    @Override
    public OrderMemberSnapshot save(OrderMemberSnapshot entity) {
        return orderMemberSnapshotRepository.save(entity);
    }

    @Override
    public List<SettlementOrderAggDto> getSettlementCandidatesForTicketDates(List<Long> ticketDateIds) {
        return orderAdvanceRepositoryImpl.getSettlementCandidatesForTicketDates(ticketDateIds);
    }
}
