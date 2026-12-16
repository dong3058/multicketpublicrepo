package com.yeogong.demo.event.event;

/**
 * 본인인증 재인증으로 전화번호만 바뀐 경우(실명은 그대로) 발행하는
 * {@code OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC} outbox 이벤트 payload — 실명까지 바뀐
 * 경우는 {@code Member.resetBusinessAuthCompleted()}가 유도하는 계좌 인증 재검증(acctchk STEP1~4)
 * 흐름이 최신 전화번호까지 함께 반영하므로({@code PlatformPartnerClientService.upsert}가 그 시점의
 * {@code Member.phoneNumber}를 그대로 읽는다) 이 이벤트를 별도로 발행하지 않는다(task.md 3번).
 *
 * <p>이미 등록된 정산 파트너("정보등록")의 연락처(noTel)만 최신 값으로 재동기화하면 되므로, 계좌 인증
 * 재검증(창작자의 팝업 조작 필요)까지는 요구하지 않는다 — {@code IdentityVerificationService#verifyIdentity}가
 * 발행하고, {@code RabbitMqManager.processByType}이 outboxEventQueue 소비 중 커밋 이후 비동기로
 * 소비한다.</p>
 */
public record BusinessAuthPartnerContactSyncEvent(Long memberId) {
}
