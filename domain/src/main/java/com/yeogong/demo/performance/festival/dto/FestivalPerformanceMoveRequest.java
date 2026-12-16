package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record FestivalPerformanceMoveRequest(
        @Schema(description = "공연을 옮겨 넣을 축제 카드 id", example = "15")
        @NotNull
        Long targetGroupId
) {
}
