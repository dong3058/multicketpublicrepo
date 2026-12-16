package com.yeogong.demo.event.event;

import java.time.LocalDateTime;

/**
 * 화이트리스트에 없는 이메일 도메인으로 가입한 창작자를 PENDING 승인 절차 없이 바로 COMPLETE
 * 처리하면서, 관리자가 참고할 수 있도록 Slack으로만 알리는 outbox 이벤트. {@code MemberService.create()}가
 * Member 저장(같은 트랜잭션)과 같이 적재하고, 실제 Slack 발송은 CDC → RabbitMQ를 거쳐
 * {@code RabbitMqManager}의 outbox 소비 로직이 처리한다(InquiryCreatedSlackEvent와 동일한 이유 —
 * Slack 웹훅은 동기 HTTP 호출이라 트랜잭션 안에서 직접 부르면 안 된다).
 */
public record CreatorWhitelistBypassSlackEvent(
        Long memberId,
        String nickName,
        String email,
        LocalDateTime createdAt
) {
}
