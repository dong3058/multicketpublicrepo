package com.yeogong.demo.event.event;

/**
 * 창작자 가입 승인 문의(MEMBER_STATUS) 반려에 대한 메일 발송을 요청하는 outbox 이벤트.
 * {@code InquiryService.handleReject()}가 도메인 변경(회원 하드 삭제 포함)과 같은 트랜잭션 안에서
 * {@link com.yeogong.demo.outbox.OutboxEventPublisher}로 적재하고, 실제 발송은 CDC → RabbitMQ를
 * 거쳐 {@code RabbitMqManager}의 outbox 소비 로직이 처리한다 — 반려 자체가 롤백되면 outbox row도
 * 커밋되지 않으므로 메일도 나가지 않는다.
 *
 * <p>회원 row는 반려 처리 시 하드 삭제되므로, 엔티티가 아니라 삭제 전에 미리 뽑아둔 원시 타입
 * (email/nickName/rejectReason)만 담는다 — outbox payload가 JSON으로 직렬화되어 MQ 컨슈머
 * 스레드에서 역직렬화되므로 지연 로딩 필드를 담으면 LazyInitializationException이 날 수 있다. 이메일
 * 알림 수신 설정({@code emailNotificationEnabled})도 같은 이유로, 삭제되기 전인
 * {@code InquiryService.handleReject()}에서 미리 읽어 담는다 — 삭제 후에는 회원 row 자체가 없어
 * 다시 조회할 방법이 없다. {@code RabbitMqManager}의 outbox 소비 로직은 이 값이 true일 때만
 * 실제로 발송한다.</p>
 */
public record MemberRejectedMailEvent(
        String email,
        String nickName,
        String rejectReason,
        boolean emailNotificationEnabled
) {
}
