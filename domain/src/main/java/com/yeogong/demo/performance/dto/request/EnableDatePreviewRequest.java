package com.yeogong.demo.performance.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "공연 등록 전 회차 후보 날짜 미리보기 요청 — 저장 없이 계산만 한다")
public class EnableDatePreviewRequest {

    @NotNull
    @Schema(description = "공연 기간 시작일(포함)", example = "2026-10-01")
    private LocalDate startDate;

    @NotNull
    @Schema(description = "공연 기간 종료일(포함)", example = "2026-11-30")
    private LocalDate endDate;

    @NotEmpty
    @Valid
    @Schema(description = "요일별 공연 시작 시각. 한 요일에 회차가 여러 개면 같은 요일 bit로 항목을 여러 개 보낸다")
    private List<EnableDatePreviewScheduleRequest> schedules;
}
