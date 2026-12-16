package com.yeogong.demo.payment.service;

import io.portone.sdk.server.payment.PaymentMethodTransfer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link PaymentMethodLabelResolver} — PortOne SDK 결제수단을 한글 라벨로 바꾼다.
 *
 * <p>예전엔 {@code PaymentMethodResolutionServiceTest}가 PortOne 결제건 목을 통해 이 변환까지 함께 검증했는데,
 * 변환이 infra({@code PaymentClientService} → {@code PgPayment.methodLabel})로 옮겨 가면서 따로 검증한다.</p>
 */
class PaymentMethodLabelResolverTest {

    @Test
    @DisplayName("계좌이체 결제수단은 '계좌이체'로 바꾼다")
    void transfer_isDescribedAsTransfer() {
        assertThat(PaymentMethodLabelResolver.describe(new PaymentMethodTransfer(null, null))).isEqualTo("계좌이체");
    }

    @Test
    @DisplayName("결제수단이 없으면 null을 돌려준다")
    void nullMethod_returnsNull() {
        assertThat(PaymentMethodLabelResolver.describe(null)).isNull();
    }
}
