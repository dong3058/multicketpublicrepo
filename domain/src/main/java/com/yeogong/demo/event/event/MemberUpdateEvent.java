package com.yeogong.demo.event.event;

/**
 * 회원 정보(캐시 대상) 변경 outbox 이벤트. record 전환 이유는 {@link UserDelEvent} 참고 —
 * outbox payload로 JSON 왕복해야 하므로 record가 안전하다.
 */
public record MemberUpdateEvent(Long id) {
}
