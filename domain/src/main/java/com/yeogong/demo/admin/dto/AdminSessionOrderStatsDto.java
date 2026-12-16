package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

/**
 * 관리자 공연 통계 — 회차별 주문 건수·매출 집계 전용 내부 DTO. API 응답으로 직접 노출되지 않고,
 * {@code AdminService#getPerformanceStatistics}가 {@link AdminSessionSeatStatsDto}(매수)와 병합해
 * 최종 응답({@link AdminSessionStatisticsDto})을 만드는 데만 쓰인다.
 *
 * <p>{@code OrderAdvanceRepositoryImpl#getSessionStatistics}가 회차(ticketDate) 전체를 LEFT JOIN 하고
 * 주문이 하나도 없는 회차도 0건으로 포함해 반환한 결과를 그대로 담는다. 매수(좌석) 집계를 여기 같이
 * 넣지 않는 이유는 {@link AdminSessionSeatStatsDto} 참고 — ticket_purchase_log 조인 시의 fan-out이
 * 이 DTO의 order 레벨 집계(건수·매출)를 중복 합산시키기 때문이다.</p>
 */
@Getter
public class AdminSessionOrderStatsDto {

    @Schema(description = "회차(TicketDate) ID")
    private final Long ticketDateId;

    @Schema(description = "회차 일시")
    private final LocalDateTime enableDate;

    @Schema(description = "회차 정원")
    private final Long capacity;

    @Schema(description = "예매 건수 (SUCCESS 상태 주문 수)")
    private final Long reservationCount;

    @Schema(description = "취소 건수 (CANCEL 상태 주문 수)")
    private final Long cancelCount;

    @Schema(description = "매출 (SUCCESS/CANCEL 주문의 paidAmount 합계 — 취소분은 환불된 만큼 이미 줄어든 금액)")
    private final Long revenue;

    public AdminSessionOrderStatsDto(Long ticketDateId, LocalDateTime enableDate, Long capacity,
                                      Long reservationCount, Long cancelCount, Long revenue) {
        this.ticketDateId = ticketDateId;
        this.enableDate = enableDate;
        this.capacity = capacity;
        this.reservationCount = reservationCount != null ? reservationCount : 0L;
        this.cancelCount = cancelCount != null ? cancelCount : 0L;
        this.revenue = revenue != null ? revenue : 0L;
    }
}
