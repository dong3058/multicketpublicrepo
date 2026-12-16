package com.yeogong.demo.banner.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "홈 배너 수정 요청 (imageUrl/linkUrl/노출기간은 전량 교체, title/content는 " +
        "null이면 기존 값 유지)")
public class BannerUpdateRequest {

    @NotBlank
    @Schema(description = "배너 이미지 CDN URL", example = "https://cdn.example.com/img/banner/uuid.jpg")
    private String imageUrl;

    @Schema(description = "배너 클릭 시 이동 링크(선택)", example = "https://yeogong.com/performance/1")
    private String linkUrl;

    @NotNull
    @Schema(description = "노출 시작 일시", example = "2026-01-01T00:00:00")
    private LocalDateTime exposureStartDate;

    @NotNull
    @Schema(description = "노출 종료 일시", example = "2026-03-01T00:00:00")
    private LocalDateTime exposureEndDate;

    @Schema(description = "배너 제목. null이면 기존 값 유지 — 지우고 싶으면 빈 문자열(\"\")을 보내세요.",
            example = "여름 뮤지컬 페스티벌", nullable = true)
    private String title;

    @Schema(description = "배너 내용. null이면 기존 값 유지 — 지우고 싶으면 빈 문자열(\"\")을 보내세요.",
            example = "8월 한 달간 참여 공연 전체 10% 할인", nullable = true)
    private String content;
}
