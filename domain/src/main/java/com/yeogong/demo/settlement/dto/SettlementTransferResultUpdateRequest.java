package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "정산 지급요청 결과 정정 요청 (관리자) — KG이니시스 송금결과와 대조해 어긋난 결과를 바로잡는다")
public record SettlementTransferResultUpdateRequest(
        @Schema(description = "바꿀 상태 — REQUESTED(성공, 이니시스에 접수됨) 또는 FAILED(실패)", example = "REQUESTED",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull
        SettlementStatus status,
        @Schema(description = "정정 사유 — 정산의 lastTransferError와 지급요청 inbox 실패 사유에 함께 남는다",
                example = "이니시스 송금결과 조회에서 지급 완료 확인", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank
        @Size(max = 400)
        String reason
) {
}
