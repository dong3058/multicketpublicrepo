package com.yeogong.demo.report.dto;

import com.yeogong.demo.report.ReportReason;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "공연 신고 생성 요청")
public class ReportCreateRequest {

    @NotNull
    @Schema(description = "신고할 공연 ID — 창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)만 가능", example = "1")
    private Long performanceId;

    @NotNull
    @Schema(description = "신고 사유 — 정해진 값 중에서만 선택 가능(자유 텍스트 아님)", example = "COPYRIGHT_INFRINGEMENT")
    private ReportReason reason;
}
