package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

@Getter
@Schema(description = "정산 목록 조회 응답 (관리자)")
public class SettlementListResponse {

    @Schema(description = "정산 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<SettlementListDto> data;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 1번 — SettlementListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 생성일 필터")
    private final LocalDate appliedCreateDate;

    @Schema(description = "적용된 검색 키워드")
    private final String appliedKeyword;

    @Schema(description = "적용된 정산 처리 상태 필터 — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)")
    private final SettlementStatus appliedStatus;

    public SettlementListResponse(List<SettlementListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null, null);
    }

    public SettlementListResponse(List<SettlementListDto> data, Boolean hasNext,
                                   LocalDate appliedCreateDate, String appliedKeyword,
                                   SettlementStatus appliedStatus) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedCreateDate = appliedCreateDate;
        this.appliedKeyword = appliedKeyword;
        this.appliedStatus = appliedStatus;
    }
}
