package com.yeogong.demo.admin.dto;

import com.yeogong.demo.performance.Performance;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

/**
 * 관리자 공연 통계 — 회차(ticketDate) 하나에 대한 예매 현황(최종 응답 DTO).
 *
 * <p>{@link AdminSessionOrderStatsDto}(건수·매출, {@code getSessionStatistics})와
 * {@link AdminSessionSeatStatsDto}(매수, {@code getSessionSeatStatistics}) — 서로 다른 쿼리 두 개의
 * 결과를 {@link #of}에서 ticketDateId 기준으로 병합해 만든다. 두 쿼리로 나뉜 이유는
 * {@link AdminSessionSeatStatsDto} 참고.</p>
 */
@Getter
public class AdminSessionStatisticsDto {

    @Schema(description = "회차(TicketDate) ID")
    private final Long ticketDateId;

    @Schema(description = "회차 일시")
    private final LocalDateTime enableDate;

    @Schema(description = "회차 정원")
    private final Long capacity;

    @Schema(description = "총 판매 좌석수 — 해당 회차에서 현재 SUCCESS 처리된 주문의 매수 총합")
    private final long totalSoldSeats;

    @Schema(description = "현재 예매 인원 — PENDING(결제 대기 포함)+SUCCESS 상태 주문의 매수 총합")
    private final long currentReservationSeats;

    @Schema(description = "잔여 인원 = 정원 - 현재 예매 인원")
    private final long remainingSeats;

    @Schema(description = "예매 건수 (SUCCESS 상태 주문 수)")
    private final Long reservationCount;

    @Schema(description = "취소 건수 (CANCEL 상태 주문 수)")
    private final Long cancelCount;

    @Schema(description = "매출 (SUCCESS/CANCEL 주문의 paidAmount 합계 — 취소분은 환불된 만큼 이미 줄어든 금액)")
    private final Long revenue;

    @Schema(description = "좌석 판매 비율 = 총 판매 좌석수 / 정원 * 100")
    private final double occupancyRate;

    @Schema(description = "판매 상태 (UPCOMING=판매예정, ON_SALE=판매중, CLOSED=판매종료)")
    private final AdminSaleStatus saleStatus;

    private AdminSessionStatisticsDto(Long ticketDateId, LocalDateTime enableDate, Long capacity,
                                       long totalSoldSeats, long currentReservationSeats, long remainingSeats,
                                       Long reservationCount, Long cancelCount, Long revenue,
                                       AdminSaleStatus saleStatus) {
        this.ticketDateId = ticketDateId;
        this.enableDate = enableDate;
        this.capacity = capacity;
        this.totalSoldSeats = totalSoldSeats;
        this.currentReservationSeats = currentReservationSeats;
        this.remainingSeats = remainingSeats;
        this.reservationCount = reservationCount;
        this.cancelCount = cancelCount;
        this.revenue = revenue;
        this.occupancyRate = (capacity != null && capacity > 0) ? totalSoldSeats * 100.0 / capacity : 0.0;
        this.saleStatus = saleStatus;
    }

    /**
     * @param seatStats 같은 ticketDateId의 매수 집계 — 주문이 없어 {@link AdminSessionSeatStatsDto}
     *                  결과 자체가 없는(맵에 키가 없는) 회차는 null로 넘어오며 전부 0으로 처리한다.
     */
    public static AdminSessionStatisticsDto of(AdminSessionOrderStatsDto orderStats, AdminSessionSeatStatsDto seatStats,
                                                LocalDateTime seasonStartDate, LocalDateTime now) {
        long totalSoldSeats = seatStats != null ? seatStats.getTotalSoldSeats() : 0L;
        long currentReservationSeats = seatStats != null ? seatStats.getCurrentReservationSeats() : 0L;
        Long capacity = orderStats.getCapacity();
        long remainingSeats = capacity != null ? Math.max(capacity - currentReservationSeats, 0L) : 0L;

        return new AdminSessionStatisticsDto(
                orderStats.getTicketDateId(), orderStats.getEnableDate(), capacity,
                totalSoldSeats, currentReservationSeats, remainingSeats,
                orderStats.getReservationCount(), orderStats.getCancelCount(), orderStats.getRevenue(),
                AdminSaleStatus.of(seasonStartDate, orderStats.getEnableDate(), now));
    }
}
