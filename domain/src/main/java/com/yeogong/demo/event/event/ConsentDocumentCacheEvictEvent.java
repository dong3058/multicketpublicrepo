package com.yeogong.demo.event.event;

import com.yeogong.demo.member.port.MemberAuthStore;/**
 * 약관 문서(ConsentDocument)가 새로 등록/교체됐을 때 "현재 문서 목록" Redis 캐시 무효화를 요청하는
 * outbox 이벤트 — task.md 추가 지시(2차) 4번. {@code ConsentDocumentService.register()}가 도메인
 * 변경과 같은 트랜잭션에 {@link com.yeogong.demo.outbox.OutboxEventPublisher}로 적재한다. 실제
 * 무효화는 CDC → RabbitMQ({@code outboxEventQueue})를 거쳐 {@code RabbitMqManager}의 outbox 소비
 * 로직({@code processByType})이 {@code ConsentDocumentRedisService.evictCurrentDocuments()}를
 * 호출해 처리한다 — 다른 캐시 무효화 이벤트(MaintenanceRedisEvictEvent,
 * PerformanceDetailCacheEvictEvent)와 동일한 경로다.
 *
 * <p>{@code generation}은 이 교체로 새로 생성된 {@code ConsentCacheGeneration}의 id(task.md 3차
 * 지시 1·2·4번) — 회원 정보 캐시(member-info-key-*)를 세대별로 구분하기 위한 값이다.
 * {@code RedisUserInfoService.rotateMemberInfoGeneration}이 이 값으로 현재 세대를 교체하고,
 * 직전 세대의 캐시 키만 SCAN+UNLINK로 지운다.</p>
 */
public record ConsentDocumentCacheEvictEvent(Long generation) {
}
