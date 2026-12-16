package com.yeogong.demo.performance.dto.reponse;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "메인 배너 공연 항목")
public class MainBannerPerformanceDto {

    @Schema(description = "공연 ID — 배너 클릭 시 상세 화면 이동용", example = "1",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "포스터 이미지 URL", example = "https://cdn.example.com/poster.jpg", nullable = true)
    private final String posterUrl;

    @Schema(description = "공연명", example = "햄릿", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String title;

    @Schema(description = "공연 시작일", example = "2026-12-01T19:00:00", nullable = true)
    private final LocalDateTime startDate;

    @Schema(description = "공연 종료일 — 오픈런 공연은 null", example = "2026-12-31T19:00:00", nullable = true)
    private final LocalDateTime endDate;

    @Schema(description = "공연장소명", example = "대학로 예술극장", nullable = true)
    private final String venueName;

    public MainBannerPerformanceDto(Long id, String posterUrl, String title, LocalDateTime startDate,
                                    LocalDateTime endDate, String venueName) {
        this.id = id;
        this.posterUrl = posterUrl;
        this.title = title;
        this.startDate = startDate;
        this.endDate = endDate;
        this.venueName = venueName;
    }
}
