package com.yeogong.demo.member.domain;

/**
 * {@code BusinessAuth}의 PortOne 파트너 등록/수정 진행 상태 — DB 저장(트랜잭션)과 PortOne 호출
 * (outbox/CDC 비동기 파이프라인)을 분리하면서 도입했다. row가 생성되는 시점엔 항상
 * {@code PENDING}이고, {@code RabbitMqManager}의 outbox 소비 로직이 PortOne 호출 결과에 따라
 * {@code SUCCESS}/{@code FAIL}로 바꾼다.
 *
 * <p>{@code SettlementStatus}(정산)와 달리 {@code SUCCESS}를 종결 상태로 두지 않는다 — 정산은 한 번
 * 이체되면 되돌릴 수 없는 금전 이동이라 SUCCESS 이후 재전이를 막아야 하지만, 계좌 인증은 이미
 * SUCCESS(등록 완료)인 상태에서도 창작자가 계좌 정보를 다시 바꿔 재검증이 필요해질 수 있다
 * ({@code BusinessAuthService.update()}의 accountInfoUnchanged 분기 참고) — 그래서
 * {@code BusinessAuth.markSuccess()}/{@code markFail()}은 guard 없이 자유롭게 전이한다.</p>
 */
public enum BusinessAuthRegistrationStatus {
    PENDING,
    SUCCESS,
    FAIL
}
