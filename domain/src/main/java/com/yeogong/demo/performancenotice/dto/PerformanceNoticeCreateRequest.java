package com.yeogong.demo.performancenotice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "공연 공지 등록 요청")
public class PerformanceNoticeCreateRequest {

    @NotBlank
    @Size(max = 100)
    @Schema(description = "제목", example = "공연 시작 시간 변경 안내", requiredMode = Schema.RequiredMode.REQUIRED)
    private String title;

    @NotBlank
    @Schema(description = "본문", example = "12월 3일 회차는 19시 30분에 시작합니다.", requiredMode = Schema.RequiredMode.REQUIRED)
    private String content;

    @Schema(description = "대상 회차 id — 특정 회차 예매자에게만 알릴 때 지정, 생략하면 공연 전체 예매자 대상", example = "12")
    private Long ticketDateId;
}
