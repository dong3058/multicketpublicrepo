package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Schema(description = "KeywordType 별 활성/비활성 키워드 상태")
@Getter
public class KeywordStatusDto {

    @Schema(
            description = "현재 활성화된 키워드 목록 (Redis에 적재되어 검색에 사용 중)",
            example = "[\"뮤지컬\", \"연극\"]"
    )
    private final List<String> active;

    @Schema(
            description = "soft delete 된 키워드 목록 (검색에서 제외됨)",
            example = "[\"오페라\"]"
    )
    private final List<String> inactive;

    public KeywordStatusDto(List<String> active, List<String> inactive) {
        this.active = active;
        this.inactive = inactive;
    }
}
