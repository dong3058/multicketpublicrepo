package com.yeogong.demo.event.event;

/**
 * 국내 공연 자동완성(Redis) 문서 동기화 요청 outbox 이벤트 — 공연 등록/수정/삭제가 도메인 변경과 같은
 * 트랜잭션에서 적재하고, 커밋 이후 {@code RabbitMqManager}가 {@code PerformanceAutoCompleteSyncService.sync()}로
 * 처리한다. 제목·공연장을 싣지 않고 공연 id만 싣는다 — 소비 시점에 DB를 다시 읽어 삭제됐으면 제거, 아니면
 * 최신 값으로 upsert하므로 순서가 뒤바뀌거나 재시도돼도 결과가 같다.
 */
public record PerformanceAutoCompleteSyncEvent(Long performanceId) {
}
