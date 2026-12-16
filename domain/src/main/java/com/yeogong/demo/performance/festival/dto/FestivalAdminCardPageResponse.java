package com.yeogong.demo.performance.festival.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "관리자 축제 카드 목록 한 페이지")
public record FestivalAdminCardPageResponse(
        List<FestivalAdminCardResponse> items,
        @Schema(description = "다음 페이지가 있는지", example = "true")
        boolean hasNext,
        @Schema(description = "다음 요청의 cursorId로 넘길 값(마지막 항목의 groupId). 다음 페이지가 없으면 null", example = "15", nullable = true)
        Long nextCursorId
) {

    public static FestivalAdminCardPageResponse of(List<FestivalAdminCardResponse> items, boolean hasNext) {
        return new FestivalAdminCardPageResponse(items, hasNext,
                hasNext ? items.get(items.size() - 1).groupId() : null);
    }
}
