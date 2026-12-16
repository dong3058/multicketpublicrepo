package com.yeogong.demo.event.event;

/**
 * 연극제·축제 탭 목록 캐시 무효화 요청 outbox 이벤트 — 매일 묶음 재계산과 관리자 숨기기/합치기가 같은 트랜잭션에서
 * 적재하고, 커밋 이후 {@code RabbitMqManager}가 {@code FestivalCardCacheService.invalidateAll()}을 부른다.
 * 캐시 전체를 비우므로 페이로드가 없다.
 */
public record FestivalCardCacheEvictEvent() {
}
