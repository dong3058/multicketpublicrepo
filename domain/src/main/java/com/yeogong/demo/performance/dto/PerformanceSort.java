package com.yeogong.demo.performance.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "공연 목록 정렬 기준")
public enum PerformanceSort {

    @Schema(description = "공연 시작일 가까운 순 (기본값) — 시작일 오름차순, 같으면 id 오름차순. 커서: cursorId + cursorStartDate")
    IMMINENT,

    @Schema(description = "최신 등록순 — id 내림차순. 커서: cursorId")
    LATEST,

    @Schema(description = "최저가순 — 가격 오름차순(가격 없음은 0원으로 취급), 같으면 id 오름차순. 커서: cursorId + cursorPrice")
    PRICE_ASC
}
