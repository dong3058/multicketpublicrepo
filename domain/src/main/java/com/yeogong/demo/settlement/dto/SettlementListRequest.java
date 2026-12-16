package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "정산 목록 조회 요청 (커서 페이지네이션)")
public class SettlementListRequest {

    @Min(0)
    @Schema(description = "커서 ID — 직전 응답 마지막 항목 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;

    @Schema(description = "생성일 필터 (해당 날짜에 생성된 정산만 조회)", example = "2025-06-18")
    private LocalDate createDate;

    @Schema(description = "검색 키워드 — 정산 대상 회원(창작자)의 닉네임·이메일 부분 일치(이메일로도 검색 가능)", example = "creator@test.com")
    private String keyword;

    @Schema(description = "정산 처리 상태 필터 — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)")
    private SettlementStatus status;
}
