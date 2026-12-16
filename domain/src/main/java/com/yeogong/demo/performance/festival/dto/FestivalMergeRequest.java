package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record FestivalMergeRequest(
        @Schema(description = "공연을 옮겨 받을 카드 id — 경로 카드의 공연이 모두 이 카드로 옮겨지고, 공연이 빈 경로 카드는 목록에서 사라진다", example = "15")
        @NotNull
        Long targetGroupId
) {
}
