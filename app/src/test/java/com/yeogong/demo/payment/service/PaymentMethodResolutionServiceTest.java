package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.PgPaymentFixtures;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * task.md(추가 지시 2번) — 이 클래스에 모은 "PortOne 결제수단 실시간 조회 + 실패해도 null" 로직은
 * 원래 {@code AdminOrderService}에만 있던 테스트({@code AdminOrderServiceTest}의 옛
 * enrichesEachItemWithPaymentMethod 등)가 검증하던 것과 같다 — 여기로 옮겨온 뒤 그쪽 테스트는
 * "resolveLabel 결과를 어떻게 쓰는지"만 검증하도록 단순해졌다.
 */
@ExtendWith(MockitoExtension.class)
class PaymentMethodResolutionServiceTest {

    @Mock private PaymentGateway paymentClientService;

    @InjectMocks
    private PaymentMethodResolutionService paymentMethodResolutionService;

    @Test
    @DisplayName("paymentId가 null이면 PortOne을 호출하지 않고 null을 반환한다")
    void nullPaymentId_returnsNullWithoutCallingPortOne() {
        assertThat(paymentMethodResolutionService.resolveLabel(null)).isNull();
    }

    @Test
    @DisplayName("PG 조회 결과에 결제수단 라벨이 있으면 그대로 반환한다")
    void recognizedPayment_returnsDescribedLabel() {
        when(paymentClientService.getPayment("pay-1")).thenReturn(PgPaymentFixtures.paid(10_000L, "계좌이체"));

        assertThat(paymentMethodResolutionService.resolveLabel("pay-1")).isEqualTo("계좌이체");
    }

    @Test
    @DisplayName("결제수단을 알 수 없는 결제건이면(아직 승인 전 등) null을 반환한다")
    void unrecognizedPayment_returnsNull() {
        when(paymentClientService.getPayment("pay-1")).thenReturn(PgPaymentFixtures.other("ReadyPayment"));

        assertThat(paymentMethodResolutionService.resolveLabel("pay-1")).isNull();
    }

    @Test
    @DisplayName("PortOne에 결제 기록이 없으면(PaymentRecordNotFoundException) 예외를 전파하지 않고 null을 반환한다")
    void recordNotFound_returnsNullWithoutPropagating() {
        when(paymentClientService.getPayment("pay-1"))
                .thenThrow(new PaymentRecordNotFoundException("결제건 없음", null));

        assertThat(paymentMethodResolutionService.resolveLabel("pay-1")).isNull();
    }

    @Test
    @DisplayName("예상치 못한 런타임 예외(서킷브레이커 오픈 등)도 전파하지 않고 null을 반환한다")
    void unexpectedFailure_returnsNullWithoutPropagating() {
        when(paymentClientService.getPayment("pay-1")).thenThrow(new RuntimeException("서킷브레이커 오픈"));

        assertThat(paymentMethodResolutionService.resolveLabel("pay-1")).isNull();
    }
}
