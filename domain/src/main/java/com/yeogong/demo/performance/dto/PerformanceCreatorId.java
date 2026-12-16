package com.yeogong.demo.performance.dto;

/** performance.id → 등록 창작자(member) id 매핑 — 정산 자동 배치가 여러 공연의 창작자 id를 한 번에 조회할 때 쓴다. */
public record PerformanceCreatorId(Long performanceId, Long creatorId) {
}
