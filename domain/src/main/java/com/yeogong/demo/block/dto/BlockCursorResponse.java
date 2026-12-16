package com.yeogong.demo.block.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

@Getter
@RequiredArgsConstructor
@Schema(description = "차단 목록 커서 페이지네이션 응답")
public class BlockCursorResponse {

    @Schema(description = "차단 목록 (blockId 최신순)", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<BlockItemDto> items;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;
}
