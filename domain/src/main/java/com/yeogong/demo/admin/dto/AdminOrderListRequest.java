package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "관리자 — 특정 회원의 구매/주문 내역 목록 조회 요청")
public class AdminOrderListRequest {

    @NotNull
    @Schema(description = "조회할 회원 ID (일반/창작자 공통 — 구매자 기준)", example = "1")
    private Long memberId;

    @Schema(description = "커서 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;
}
