package com.yeogong.demo.banner.dto;

import com.yeogong.demo.banner.Banner;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "홈 배너 응답")
public class BannerResponse {

    @Schema(description = "배너 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "배너 이미지 CDN URL", example = "https://cdn.example.com/img/banner/uuid.jpg")
    private final String imageUrl;

    @Schema(description = "배너 클릭 시 이동 링크", example = "https://yeogong.com/performance/1")
    private final String linkUrl;

    @Schema(description = "노출 시작 일시", example = "2026-01-01T00:00:00")
    private final LocalDateTime exposureStartDate;

    @Schema(description = "노출 종료 일시", example = "2026-03-01T00:00:00")
    private final LocalDateTime exposureEndDate;

    @Schema(description = "배너 제목", example = "여름 뮤지컬 페스티벌", nullable = true)
    private final String title;

    @Schema(description = "배너 내용", example = "8월 한 달간 참여 공연 전체 10% 할인", nullable = true)
    private final String content;

    public BannerResponse(Long id, String imageUrl, String linkUrl, LocalDateTime exposureStartDate,
                           LocalDateTime exposureEndDate, String title, String content) {
        this.id = id;
        this.imageUrl = imageUrl;
        this.linkUrl = linkUrl;
        this.exposureStartDate = exposureStartDate;
        this.exposureEndDate = exposureEndDate;
        this.title = title;
        this.content = content;
    }

    public static BannerResponse from(Banner banner) {
        return new BannerResponse(banner.getId(), banner.getImageUrl(), banner.getLinkUrl(),
                banner.getExposureStartDate(), banner.getExposureEndDate(), banner.getTitle(), banner.getContent());
    }
}
