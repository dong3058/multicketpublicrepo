package com.yeogong.demo.block.dto;

import com.yeogong.demo.performance.Performance;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
@Schema(description = "차단 목록 항목")
public class BlockItemDto {

    @Schema(description = "차단 ID (다음 페이지 cursor 값)", example = "1")
    private final Long blockId;

    @Schema(description = "차단된 공연 ID")
    private final Long performanceId;

    @Schema(description = "공연명")
    private final String title;

    @Schema(description = "포스터 URL")
    private final String posterUrl;

    @Schema(description = "공연장명")
    private final String venueName;

    private BlockItemDto(Long blockId, Performance performance) {
        this.blockId = blockId;
        this.performanceId = performance.getId();
        this.title = performance.getTitle();
        this.posterUrl = performance.getPosterUrl();
        this.venueName = performance.getVenue_name();
    }

    public static BlockItemDto from(Long blockId, Performance performance) {
        return new BlockItemDto(blockId, performance);
    }
}
