package com.yeogong.demo.notice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// task.md(공지 관련 추가 지시 6번) — 일반 화면(비관리자)용 공고 목록 조회 요청. 관리자용
// NoticeListRequest와 달리 필터가 없고(타입/만료일 상관없이 전체) 커서만 받는다.
@Getter
@Setter
@NoArgsConstructor
@Schema(description = "공고 목록 조회 요청 - 일반 화면용 (커서 페이지네이션)")
public class NoticePublicListRequest {

    @Min(0)
    @Schema(description = "커서 ID — 직전 응답 마지막 항목 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;
}
