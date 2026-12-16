package com.yeogong.demo.notice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "공고 목록 조회 응답 - 일반 화면용")
public class NoticePublicListResponse {

    @Schema(description = "공고 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<NoticeResponse> data;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    public NoticePublicListResponse(List<NoticeResponse> data, Boolean hasNext) {
        this.data = data;
        this.hasNext = hasNext;
    }
}
