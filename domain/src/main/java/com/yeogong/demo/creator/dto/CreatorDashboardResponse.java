package com.yeogong.demo.creator.dto;

import com.yeogong.demo.ticket.dto.SeasonTabDto;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
public class CreatorDashboardResponse {

    @Schema(description = "일별 예매 추이 (꺾은선 그래프용)")
    private final List<DailyBookingTrendDto> dailyTrend;

    // v1은 1.0.0 베이스라인 계약을 유지한다 — 구간 없는 D-Day 카운트(#154)는 v2에서만 적용된다
    // (CreatorDashboardResponseV2, api-versioning 스킬 참고).
    @Schema(description = "공연 D-Day별 예매 시점 분포 (히스토그램용)")
    private final List<DdayBookingBucketDto> ddayDistribution;

    @Schema(description = "회차별 예매 현황 (총좌석·판매량·예매율)")
    private final List<SessionOccupancyDto> sessionOccupancy;

    @Schema(description = "동일 장르·지역 평균 대비 내 공연 예매율 벤치마크 (내 예매율은 선택 시즌 기준)")
    private final BenchmarkDto benchmark;

    @Schema(description = "통계 기준 시즌 ID. 시즌이 없으면 null")
    private final Long selectedSeasonId;

    @Schema(description = "시즌 선택 목록(최근 시즌 → 지난 시즌)")
    private final List<SeasonTabDto> seasons;

    public CreatorDashboardResponse(List<DailyBookingTrendDto> dailyTrend,
                                    List<DdayBookingBucketDto> ddayDistribution,
                                    List<SessionOccupancyDto> sessionOccupancy,
                                    BenchmarkDto benchmark,
                                    Long selectedSeasonId,
                                    List<SeasonTabDto> seasons) {
        this.dailyTrend = dailyTrend;
        this.ddayDistribution = ddayDistribution;
        this.sessionOccupancy = sessionOccupancy;
        this.benchmark = benchmark;
        this.selectedSeasonId = selectedSeasonId;
        this.seasons = seasons;
    }
}
