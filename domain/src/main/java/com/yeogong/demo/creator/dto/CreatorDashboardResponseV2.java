package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

// v1 CreatorDashboardResponse와 내용은 같고 ddayDistribution만 구간 묶음(DdayBookingBucketDto) 대신
// D-Day 값별 건수(DdayBookingCountDto)를 쓴다(#154, api-versioning 스킬 참고).
@Getter
public class CreatorDashboardResponseV2 {

    @Schema(description = "일별 예매 추이 (꺾은선 그래프용)")
    private final List<DailyBookingTrendDto> dailyTrend;

    @Schema(description = "공연 D-Day별 예매 건수 (구간 묶음 없이 D-Day 값 그대로, D-Day 큰 값(가장 이른 예매)부터 D-0 순)")
    private final List<DdayBookingCountDto> ddayDistribution;

    @Schema(description = "회차별 예매 현황 (총좌석·판매량·예매율)")
    private final List<SessionOccupancyDto> sessionOccupancy;

    @Schema(description = "동일 장르·지역 평균 대비 내 공연 예매율 벤치마크")
    private final BenchmarkDto benchmark;

    public CreatorDashboardResponseV2(List<DailyBookingTrendDto> dailyTrend,
                                    List<DdayBookingCountDto> ddayDistribution,
                                    List<SessionOccupancyDto> sessionOccupancy,
                                    BenchmarkDto benchmark) {
        this.dailyTrend = dailyTrend;
        this.ddayDistribution = ddayDistribution;
        this.sessionOccupancy = sessionOccupancy;
        this.benchmark = benchmark;
    }
}
