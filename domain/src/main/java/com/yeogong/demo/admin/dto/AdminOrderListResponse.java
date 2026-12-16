package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "관리자 — 회원 구매/주문 내역 목록 조회 응답")
public class AdminOrderListResponse {

    @Schema(description = "주문 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<AdminOrderListDto> data;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    public AdminOrderListResponse(List<AdminOrderListDto> data, Boolean hasNext) {
        this.data = data;
        this.hasNext = hasNext;
    }
}
