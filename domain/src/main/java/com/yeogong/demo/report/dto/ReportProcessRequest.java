package com.yeogong.demo.report.dto;

import com.yeogong.demo.report.ReportEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "신고 처리 요청")
public class ReportProcessRequest {

    @NotNull
    @Schema(description = "적용할 처리 이벤트 (COMPLETE / REJECT). 이미 처리 완료된(COMPLETED/REJECTED) " +
            "신고에 다시 보내면 400으로 거부된다.")
    private ReportEvent event;

    @NotBlank
    @Schema(description = "처리한 관리자의 소견 — 반드시 입력해야 한다.")
    private String opinion;
}
