package com.yeogong.demo.performancenotice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "공연 공지 수정 요청 — 대상 회차는 바꿀 수 없고, 수정 시 알림은 다시 보내지 않는다")
public class PerformanceNoticeUpdateRequest {

    @NotBlank
    @Size(max = 100)
    @Schema(description = "제목", requiredMode = Schema.RequiredMode.REQUIRED)
    private String title;

    @NotBlank
    @Schema(description = "본문", requiredMode = Schema.RequiredMode.REQUIRED)
    private String content;
}
