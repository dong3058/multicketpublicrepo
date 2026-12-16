package com.yeogong.demo.admin.dto;

import com.yeogong.demo.ticket.dto.SeasonTabDto;
import com.yeogong.demo.performance.Performance;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

/**
 * 관리자 공연 통계 대시보드 — 공연 하나의 총 예매 수/총 매출/취소율과 회차별 예매 현황을 담는다.
 * {@code GET /admin/performance/{performanceId}/statistics}가 반환한다.
 *
 * <p>공연 상세 조회({@code AdminPerformanceDetailResponse})와는 별개의 API 응답이다 — 관리자
 * 콘솔의 공연 상세 화면에서 통계는 필요할 때 이 API로 id 기반 지연 로딩하는 것을 전제로 분리했다.</p>
 *
 * <p>창작자 전용 통계(`/creator/dashboard/{performanceId}`)와 달리 소유권 검증
 * ({@code @IsWriter}) 없이 어떤 공연이든 조회할 수 있다 — 애초에 창작자용 서비스 메서드를 거치지 않고
 * 별도 쿼리({@code OrderAdvanceRepositoryImpl#getSessionStatistics})로 집계하기 때문이다.</p>
 */
@Getter
public class AdminPerformanceStatisticsResponse {

    @Schema(description = "공연 ID")
    private final Long performanceId;

    @Schema(description = "공연명")
    private final String performanceTitle;

    @Schema(description = "총 예매 수 (선택 시즌 회차 SUCCESS 주문 수 합계)")
    private final long totalReservationCount;

    @Schema(description = "총 취소 수 (선택 시즌 회차 CANCEL 주문 수 합계)")
    private final long totalCancelCount;

    @Schema(description = "취소율(%) = 총 취소 수 / (총 예매 수 + 총 취소 수) * 100")
    private final double cancelRate;

    @Schema(description = "총 매출 (선택 시즌 회차 SUCCESS/CANCEL 주문의 paidAmount 합계)")
    private final long totalRevenue;

    @Schema(description = "회차별 예매 현황")
    private final List<AdminSessionStatisticsDto> sessions;

    @Schema(description = "통계 기준 시즌 ID. 시즌이 없으면 null(공연 전체)")
    private final Long selectedSeasonId;

    @Schema(description = "시즌 선택 목록(최근 시즌 → 지난 시즌)")
    private final List<SeasonTabDto> seasons;

    private AdminPerformanceStatisticsResponse(Long performanceId, String performanceTitle,
                                                long totalReservationCount, long totalCancelCount,
                                                long totalRevenue, List<AdminSessionStatisticsDto> sessions,
                                                Long selectedSeasonId, List<SeasonTabDto> seasons) {
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.totalReservationCount = totalReservationCount;
        this.totalCancelCount = totalCancelCount;
        this.totalRevenue = totalRevenue;
        this.sessions = sessions;
        this.selectedSeasonId = selectedSeasonId;
        this.seasons = seasons;

        long totalOrderCount = totalReservationCount + totalCancelCount;
        this.cancelRate = totalOrderCount > 0 ? totalCancelCount * 100.0 / totalOrderCount : 0.0;
    }

    public static AdminPerformanceStatisticsResponse of(Performance performance, List<AdminSessionStatisticsDto> sessions,
                                                        Long selectedSeasonId, List<SeasonTabDto> seasons) {
        long totalReservationCount = sessions.stream().mapToLong(AdminSessionStatisticsDto::getReservationCount).sum();
        long totalCancelCount = sessions.stream().mapToLong(AdminSessionStatisticsDto::getCancelCount).sum();
        long totalRevenue = sessions.stream().mapToLong(AdminSessionStatisticsDto::getRevenue).sum();

        return new AdminPerformanceStatisticsResponse(
                performance.getId(), performance.getTitle(),
                totalReservationCount, totalCancelCount, totalRevenue, sessions, selectedSeasonId, seasons);
    }
}
