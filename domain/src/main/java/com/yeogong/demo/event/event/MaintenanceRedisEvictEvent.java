package com.yeogong.demo.event.event;

import com.yeogong.demo.userlog.domain.DeviceType;

/**
 * 점검(MAINTENANCE 타입 Notice) 데이터가 등록/수정/삭제됐을 때 점검 캐시({@code MaintenanceCacheService},
 * 로컬 캐시) 무효화를 요청하는 outbox 이벤트 — task.md 10번. 이름의 "Redis"는 예전 Redis 캐시 시절 이름을
 * outbox 타입({@code MAINTENANCE_REDIS_EVICT})과 맞춰 그대로 둔 것이다. DB 트랜잭션이 실제로 커밋된 뒤에만 캐시를 지워야 하므로(커밋 전에 지우면,
 * 롤백 시 캐시만 비고 DB는 그대로인 불일치가 생김) {@link com.yeogong.demo.outbox.OutboxEventPublisher}로
 * 도메인 변경과 같은 트랜잭션에 적재하고, 실제 무효화는 CDC → RabbitMQ를 거쳐 {@code
 * RabbitMqManager}의 outbox 소비 로직이 처리한다.
 */
public record MaintenanceRedisEvictEvent(DeviceType targetOs) {
}
