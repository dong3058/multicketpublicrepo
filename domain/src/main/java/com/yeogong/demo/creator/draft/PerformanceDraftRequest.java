package com.yeogong.demo.creator.draft;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

@Schema(description = "공연 등록 임시저장 요청 (task.md 6-7) — 등록 폼 필드 스펙과 무관하게 " +
        "프론트가 보내는 값을 그대로 저장한다")
public record PerformanceDraftRequest(

        @NotNull(message = "임시저장 내용은 필수입니다.")
        @Schema(description = "임시저장할 등록 폼 내용 (자유 형식 JSON)")
        Map<String, Object> content
) {}
