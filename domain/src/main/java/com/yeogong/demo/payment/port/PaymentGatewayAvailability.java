package com.yeogong.demo.payment.port;

/**
 * PG(PortOne) 호출 가능 여부 확인 — 서킷 브레이커가 열려 있으면 결제 진입을 막는다.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code PortOneAvailabilityGuard}이다.</p>
 */
public interface PaymentGatewayAvailability {

    void assertAvailable();
}
