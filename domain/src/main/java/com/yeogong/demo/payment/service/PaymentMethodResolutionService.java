package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.port.PaymentGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * PortOne에 결제수단을 실시간 조회해 한글 라벨로 변환하는 "부가 정보라
 * 실패해도 전체 흐름을 막지 않는다"는 패턴을 한 곳에 모았다. 원래 {@code AdminOrderService}에만
 * 있던 private 메서드였는데, 결제 확정 경로({@code PaymentService#confirm})도 같은 패턴이 필요해져
 * 별도 서비스로 뽑아 공유한다.
 *
 * <p>{@code PaymentClientService#getPayment}는 {@code @CircuitBreaker}가 걸려 있는데, 이 클래스처럼
 * "외부에서" 호출해야 그 어노테이션이 실제로 적용된다 — {@code PaymentClientService} 내부에서
 * {@code this.getPayment(...)}로 자기 자신을 호출하면(self-invocation) Spring AOP 프록시를
 * 우회해 서킷브레이커가 무력화된다. 그래서 이 로직을 {@code PaymentClientService} 안에 두지 않고
 * 별도 빈으로 분리했다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentMethodResolutionService {

    private final PaymentGateway paymentClientService;

    /**
     * paymentId로 PortOne에 결제수단을 실시간 조회해 한글 라벨로 변환한다. 조회 실패(서킷브레이커
     * 오픈, 결제 기록 없음 등)해도 예외를 던지지 않고 null을 반환한다 — 호출부가 이 값 없이도
     * 처리를 계속할 수 있어야 하는 부가 정보이기 때문이다.
     */
    public String resolveLabel(String paymentId) {
        if (paymentId == null) return null;
        try {
            return paymentClientService.getPayment(paymentId).methodLabel();
        } catch (PaymentRecordNotFoundException e) {
            log.debug("[PaymentMethod] PortOne에 결제 기록 없음 — paymentId={}", paymentId);
            return null;
        } catch (RuntimeException e) {
            log.warn("[PaymentMethod] 결제수단 조회 실패(부가 정보이므로 호출은 계속 진행) — paymentId={}, reason={}",
                    paymentId, e.getMessage());
            return null;
        }
    }
}
