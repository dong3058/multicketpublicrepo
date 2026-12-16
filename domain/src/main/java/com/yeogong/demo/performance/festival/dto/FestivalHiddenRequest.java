package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record FestivalHiddenRequest(
        @Schema(description = "true면 숨기고 false면 다시 보인다", example = "true")
        @NotNull
        Boolean hidden
) {
}
