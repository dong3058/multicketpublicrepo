package com.yeogong.demo.notice.dto;

import com.yeogong.demo.notice.NoticeType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

// task.md 4번 — 관리자 공고 목록 조회 요청 (커서 페이지네이션 + 타입/만료일 필터).
@Getter
@Setter
@NoArgsConstructor
@Schema(description = "공고 목록 조회 요청 (커서 페이지네이션)")
public class NoticeListRequest {

    @Min(0)
    @Schema(description = "커서 ID — 직전 응답 마지막 항목 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;

    @Schema(description = "공고 타입 필터")
    private NoticeType type;

    @Schema(description = "만료일 필터 — 해당 날짜에 만료(expireDate)되는 공고만 조회", example = "2026-08-18")
    private LocalDate expireDate;
}
