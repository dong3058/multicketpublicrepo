package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/**
 * 관리자 공연 통계 — 회차별 좌석(매수) 집계 전용 내부 DTO. API 응답으로 직접 노출되지 않고,
 * {@code AdminService#getPerformanceStatistics}가 {@code AdminSessionStatisticsDto}(건수/매출)와
 * 병합해 최종 응답을 만드는 데만 쓰인다.
 *
 * <p>{@code OrderAdvanceRepositoryImpl#getSessionStatistics}(건수/매출)와 별도 쿼리
 * ({@code getSessionSeatStatistics})로 분리한 이유: 매수 집계는 ticket_purchase_log를 조인해야 하는데,
 * 주문 하나가 티켓 타입별로 여러 log 행을 가질 수 있어 order 레벨 집계(건수·paidAmount 합)와 같은
 * 쿼리에 넣으면 fan-out으로 중복 합산된다.</p>
 */
@Getter
public class AdminSessionSeatStatsDto {

    private final Long ticketDateId;

    @Schema(description = "총 판매 좌석수 (SUCCESS 상태 주문의 매수 합계)")
    private final long totalSoldSeats;

    @Schema(description = "현재 예매 인원 (PENDING+SUCCESS 상태 주문의 매수 합계)")
    private final long currentReservationSeats;

    public AdminSessionSeatStatsDto(Long ticketDateId, Long totalSoldSeats, Long currentReservationSeats) {
        this.ticketDateId = ticketDateId;
        this.totalSoldSeats = totalSoldSeats != null ? totalSoldSeats : 0L;
        this.currentReservationSeats = currentReservationSeats != null ? currentReservationSeats : 0L;
    }
}
