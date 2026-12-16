package com.yeogong.demo.event.event;


import com.yeogong.demo.notice.port.UrgentNoticeCache;/**
 * 긴급 공지(점검/업데이트 등 폴링 대상) 목록 Redis 캐시 무효화 요청 outbox 이벤트 — {@code NoticeService}의
 * 등록/수정/삭제가 도메인 변경과 같은 트랜잭션에서 적재하고, 커밋 이후 {@code RabbitMqManager}가
 * {@code NoticeRedisService.evictUrgentNotice()}를 호출한다. 캐시 키가 하나뿐이라 페이로드가 없다.
 */
public record UrgentNoticeCacheEvictEvent() {
}
