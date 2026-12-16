package com.yeogong.demo.creator.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "동일 장르·지역 공연 대비 예매율 벤치마크")
public class BenchmarkDto {

    @Schema(description = "내 공연의 예매율(점유율)", example = "0.62")
    private final double myOccupancyRate;

    @Schema(description = "같은 장르·지역 다른 공연들의 평균 예매율. 비교 대상이 없으면 0.0", example = "0.45")
    private final double avgOccupancyRate;

    @Schema(description = "이 공연의 장르 목록 (비교 기준)", example = "[\"MUSICAL\"]")
    private final List<GenreType> genres;

    @Schema(description = "이 공연의 지역 (비교 기준). null이면 지역 미설정으로 비교 대상 없음")
    private final Region region;

    public BenchmarkDto(double myOccupancyRate, double avgOccupancyRate,
                        List<GenreType> genres, Region region) {
        this.myOccupancyRate = myOccupancyRate;
        this.avgOccupancyRate = avgOccupancyRate;
        this.genres = genres;
        this.region = region;
    }
}
