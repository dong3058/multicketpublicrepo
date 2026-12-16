package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.port.PaymentGatewayAvailability;
import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.payment.service.PaymentClientService;
import com.yeogong.demo.ticket.exception.TicketException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * PortOne 서킷브레이커 상태를 실제 {@link PaymentClientService} 호출 전에 미리 확인하는 공용 가드.
 *
 * <p>{@link com.yeogong.demo.payment.batch.PendingOrderScheduler}(배치)와 비슷한 "사전 체크" 패턴을
 * 실시간 경로(예매/결제확인/취소/웹훅)에도 적용한다 — CLOSED·HALF_OPEN이 아니면(=OPEN) PortOne을
 * 두드리기는커녕 그 앞단의 다른 로직(락 획득 이후의 DB 조회, 재고 차감 등)도 타지 않도록 각 호출부의
 * **맨 위**에서 막는다. 예매(`TicketPurchaseService`)는 PortOne을 직접 호출하지 않지만, 결제 단계에서
 * 어차피 막힐 주문을 미리 만들지 않기 위해 같은 가드를 예매 시작 시점에도 건다.</p>
 *
 * <p>배치(`PendingOrderScheduler`)와의 차이: 배치 게이트는 여전히 CLOSED만 허용한다(HALF_OPEN의
 * 제한된 시험 호출은 실시간 트래픽에 양보) — 이 클래스만 HALF_OPEN을 함께 허용한다.</p>
 *
 * <p>이 사전 체크와 실제 {@code PaymentClientService} 호출 사이의 레이스 컨디션(체크 시점엔 CLOSED였는데
 * 그 직후 OPEN으로 바뀌는 경우)에는 resilience4j AOP 프록시가
 * {@code io.github.resilience4j.circuitbreaker.CallNotPermittedException}을 던진다 — 이 클래스는
 * 별도로 잡지 않고 그대로 전파시키며, {@code GlobalExceptionHandler}에 전용 핸들러(503, `log.warn`,
 * Sentry 미전송)가 있다. 이 클래스가 던지는 {@link TicketException}과 메시지 톤을 맞춰뒀다.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PortOneAvailabilityGuard implements PaymentGatewayAvailability {

    private final CircuitBreakerRegistry circuitBreakerRegistry;

    private CircuitBreaker.State state() {
        return circuitBreakerRegistry
                .circuitBreaker(PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
                .getState();
    }

    /**
     * CLOSED·HALF_OPEN이 아니면(= OPEN 등) 즉시 {@link TicketException}으로 실패시켜, 이후의
     * 락 획득·DB 조회·PortOne 호출을 전부 생략한다.
     *
     * <p>HALF_OPEN도 통과시키는 이유: CLOSED만 허용하면 OPEN → HALF_OPEN으로 자동 전환된 뒤에도
     * 실시간 경로가 전부 여기서 막혀 {@code PaymentClientService}의 실제 호출(= resilience4j가 HALF_OPEN
     * 판단에 쓰는 시험 호출)이 하나도 발생하지 않는다. resilience4j는 그 시험 호출들의 성공/실패로만
     * HALF_OPEN → CLOSED/OPEN을 판단하므로, 호출 자체가 없으면 HALF_OPEN에서 영영 빠져나오지 못한다.
     * 실제 호출은 {@code PaymentClientService}의 {@code @CircuitBreaker}가 여전히 보호하고 있어
     * ({@code permittedNumberOfCallsInHalfOpenState}만큼만 실제로 통과) 여기서 HALF_OPEN을 열어줘도
     * 무제한으로 PortOne을 두드리게 되는 건 아니다.</p>
     *
     * <p>예매/결제확인/취소(사용자 요청에 동기 응답)에서는 이 예외가 그대로 클라이언트 응답이 되고,
     * 웹훅(`PaymentWebhookService.handleWebhook` 진입부, 서명 검증 직후)에서는 {@code WebhookController}의
     * {@code catch (Exception e)}까지 전파되어 500 응답 → PortOne이 웹훅을 재시도하게 만든다.</p>
     */
    @Override
    public void assertAvailable() {
        CircuitBreaker.State state = state();
        boolean available = state == CircuitBreaker.State.CLOSED || state == CircuitBreaker.State.HALF_OPEN;
        if (!available) {
            log.warn("[PortOne] 서킷브레이커가 CLOSED/HALF_OPEN 상태가 아니라 실행을 생략합니다 — state={}", state);
            throw new TicketException("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요.");
        }
    }
}
