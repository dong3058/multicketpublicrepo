package com.yeogong.demo.event.event;

/**
 * 공연 정보가 수정/삭제됐을 때 공개 상세 조회 L1(Caffeine) 캐시 무효화를 요청하는 outbox 이벤트 —
 * {@code PerformanceUpdateService.update()}/{@code deletePerformance()}가 도메인 변경과 같은
 * 트랜잭션에 {@link com.yeogong.demo.outbox.OutboxEventPublisher}로 적재한다. 실제 무효화는
 * CDC → RabbitMQ({@code outboxEventQueue})를 거쳐 {@code RabbitMqManager}의 outbox 소비 로직
 * ({@code processByType})이 {@code PerformanceDetailCacheService.invalidate()}를 호출해 처리한다 —
 * 다른 outbox 이벤트와 동일한 경로다.
 */
public record PerformanceDetailCacheEvictEvent(Long performanceId) {
}
