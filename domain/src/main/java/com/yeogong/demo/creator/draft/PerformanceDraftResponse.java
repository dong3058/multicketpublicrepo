package com.yeogong.demo.creator.draft;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Map;

@Getter
@Schema(description = "공연 등록 임시저장 조회 응답")
public class PerformanceDraftResponse {

    @Schema(description = "draft ID", example = "1")
    private final Long id;

    @Schema(description = "임시저장된 등록 폼 내용 (자유 형식 JSON)")
    private final Map<String, Object> content;

    @Schema(description = "마지막 저장 일시", example = "2025-06-01T12:00:00")
    private final LocalDateTime updateDate;

    public PerformanceDraftResponse(Long id, Map<String, Object> content, LocalDateTime updateDate) {
        this.id = id;
        this.content = content;
        this.updateDate = updateDate;
    }
}
