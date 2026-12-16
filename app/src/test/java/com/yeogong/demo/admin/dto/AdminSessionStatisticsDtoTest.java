package com.yeogong.demo.admin.dto;

import com.yeogong.demo.performance.Performance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdminSessionStatisticsDto#of} 병합 로직 검증 — {@link AdminSessionOrderStatsDto}(건수·매출)와
 * {@link AdminSessionSeatStatsDto}(매수)를 합쳐 잔여 인원/예매율을 올바르게 계산하는지 확인한다.
 * DB 없이 순수 계산만 검증하는 단위 테스트다.
 */
@DisplayName("AdminSessionStatisticsDto.of — 병합 로직")
class AdminSessionStatisticsDtoTest {

    private final LocalDateTime now = LocalDateTime.of(2026, 1, 10, 0, 0);

    @Test
    @DisplayName("잔여 인원 = 정원 - 현재 예매 인원(PENDING+SUCCESS), 예매율 = 총 판매 좌석수/정원*100")
    void computesRemainingSeatsAndOccupancyRate() {
        AdminSessionOrderStatsDto orderStats = new AdminSessionOrderStatsDto(
                1L, now.plusDays(5), 100L, 2L, 1L, 20_000L);
        AdminSessionSeatStatsDto seatStats = new AdminSessionSeatStatsDto(1L, 60L, 90L);
        Performance performance = openRunPerformance(now.minusDays(10));

        AdminSessionStatisticsDto result = AdminSessionStatisticsDto.of(orderStats, seatStats, performance.getStart_date(), now);

        assertThat(result.getCapacity()).isEqualTo(100L);
        assertThat(result.getTotalSoldSeats()).isEqualTo(60L);
        assertThat(result.getCurrentReservationSeats()).isEqualTo(90L);
        assertThat(result.getRemainingSeats()).isEqualTo(10L);   // 100 - 90
        assertThat(result.getOccupancyRate()).isEqualTo(60.0);   // 60/100*100
    }

    @Test
    @DisplayName("해당 회차에 주문이 하나도 없어 좌석 통계(seatStats)가 null이면 매수 관련 필드는 전부 0으로 처리한다")
    void nullSeatStats_treatedAsZero() {
        AdminSessionOrderStatsDto orderStats = new AdminSessionOrderStatsDto(
                1L, now.plusDays(5), 100L, 0L, 0L, 0L);
        Performance performance = openRunPerformance(now.minusDays(10));

        AdminSessionStatisticsDto result = AdminSessionStatisticsDto.of(orderStats, null, performance.getStart_date(), now);

        assertThat(result.getTotalSoldSeats()).isEqualTo(0L);
        assertThat(result.getCurrentReservationSeats()).isEqualTo(0L);
        assertThat(result.getRemainingSeats()).isEqualTo(100L);
        assertThat(result.getOccupancyRate()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("현재 예매 인원이 정원을 넘어도(초과 판매 방어 실패 등 예외 상황) 잔여 인원은 음수 대신 0으로 바닥 처리한다")
    void remainingSeatsFlooredAtZero() {
        AdminSessionOrderStatsDto orderStats = new AdminSessionOrderStatsDto(
                1L, now.plusDays(5), 10L, 1L, 0L, 10_000L);
        AdminSessionSeatStatsDto seatStats = new AdminSessionSeatStatsDto(1L, 5L, 15L); // 정원(10)보다 많음
        Performance performance = openRunPerformance(now.minusDays(10));

        AdminSessionStatisticsDto result = AdminSessionStatisticsDto.of(orderStats, seatStats, performance.getStart_date(), now);

        assertThat(result.getRemainingSeats()).isEqualTo(0L);
    }

    private Performance openRunPerformance(LocalDateTime startDate) {
        return Performance.builder()
                .kopisId("KOPIS-" + startDate.hashCode())
                .title("테스트 공연")
                .venue_name("테스트 극장")
                .start_date(startDate)
                .isOpenRun(true)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build();
    }
}
