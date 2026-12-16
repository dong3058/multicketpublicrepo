package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "정산 목록 조회 응답 (창작자)")
public class CreatorSettlementListResponse {

    @Schema(description = "정산 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<CreatorSettlementListDto> data;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    @Schema(description = "적용된 공연(performanceId) 필터")
    private final Long appliedPerformanceId;

    @Schema(description = "적용된 정산 처리 상태 필터 — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)")
    private final SettlementStatus appliedStatus;

    public CreatorSettlementListResponse(List<CreatorSettlementListDto> data, Boolean hasNext,
                                          Long appliedPerformanceId, SettlementStatus appliedStatus) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedPerformanceId = appliedPerformanceId;
        this.appliedStatus = appliedStatus;
    }
}
