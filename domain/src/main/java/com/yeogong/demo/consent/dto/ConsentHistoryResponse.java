package com.yeogong.demo.consent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "회원의 약관 타입별 현재 동의 상태 조회 응답")
public class ConsentHistoryResponse {

    @Schema(description = "타입별 현재 동의 상태 목록 (타입당 최대 1건)", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<ConsentHistoryItem> data;

    public ConsentHistoryResponse(List<ConsentHistoryItem> data) {
        this.data = data;
    }
}
