package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "소속 축제 카드를 바꾼 공연")
public record FestivalPerformanceGroupResponse(
        @Schema(description = "공연 id", example = "1203")
        Long performanceId,
        @Schema(description = "지금 소속된 축제 카드 id", example = "15")
        Long festivalGroupId,
        @Schema(description = "옮긴 카드의 축제명·회차로 바꾼 공연명 — 카드 이름이 묶음 키와 다르면 원래 공연명 그대로",
                example = "제16회 서울미래연극제 햄릿")
        String title
) {
}
