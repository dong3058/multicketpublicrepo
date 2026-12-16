package com.yeogong.demo.event.event;

/**
 * 정산 파트너(이니시스 AML 정보등록) 신규 등록({@code OutboxEventType.PLATFORM_PARTNER_REGISTER})/수정
 * ({@code PLATFORM_PARTNER_UPDATE}) outbox 이벤트 — {@code BusinessAuthService.confirmVerification}이
 * 계좌 인증 저장/갱신과 같은 트랜잭션에서 적재한다. 두 타입이 동일한 필드를 쓰므로 record 하나를
 * 공유한다({@code MemberMqEvent}처럼 내부에 type 필드를 두지 않는 이유는, 여기선 이미
 * {@code OutboxEventType} 자체가 상위에서 register/update를 구분해주기 때문이다).
 *
 * <p>계좌번호·생년월일·예금주명은 싣지 않는다 — 소비측({@code BusinessAuthService.processRegistration}
 * /{@code processUpdate})이 {@code businessAuthId}/{@code memberId}로 {@code BusinessAuth}/
 * {@code Member}를 다시 조회해 최신 값을 쓴다(그 사이 값이 바뀌었을 가능성에 안전하게 대응 —
 * {@code MemberUpdateEvent} 소비측이 스냅샷 대신 재조회하는 것과 같은 이유).</p>
 */
public record PlatformPartnerRegistrationEvent(Long businessAuthId, Long memberId, String partnerName) {
}
