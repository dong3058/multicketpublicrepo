package com.yeogong.demo.notice.dto;

import com.yeogong.demo.notice.NoticeType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

@Getter
@Schema(description = "공고 목록 조회 응답")
public class NoticeListResponse {

    @Schema(description = "공고 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<NoticeListDto> data;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 1번 — NoticeListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 공고 타입 필터")
    private final NoticeType appliedType;

    @Schema(description = "적용된 만료일 필터")
    private final LocalDate appliedExpireDate;

    public NoticeListResponse(List<NoticeListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null);
    }

    public NoticeListResponse(List<NoticeListDto> data, Boolean hasNext,
                               NoticeType appliedType, LocalDate appliedExpireDate) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedType = appliedType;
        this.appliedExpireDate = appliedExpireDate;
    }
}
