package com.yeogong.demo.payment.service;

import io.portone.sdk.server.payment.PaymentMethod;
import io.portone.sdk.server.payment.PaymentMethodCard;
import io.portone.sdk.server.payment.PaymentMethodConvenienceStore;
import io.portone.sdk.server.payment.PaymentMethodCrypto;
import io.portone.sdk.server.payment.PaymentMethodEasyPay;
import io.portone.sdk.server.payment.PaymentMethodGiftCertificate;
import io.portone.sdk.server.payment.PaymentMethodMobile;
import io.portone.sdk.server.payment.PaymentMethodTransfer;
import io.portone.sdk.server.payment.PaymentMethodVirtualAccount;

/**
 * PortOne {@link PaymentMethod}(sealed interface)를 한글 라벨로 변환하는 순수 매핑 함수.
 *
 * <p>task.md(추가 지시 2번) 전에는 {@code Order}가 결제수단을 저장하지 않아 관리자 화면
 * ({@code AdminOrderService})이 조회할 때마다 PortOne에 실시간 조회해 이 변환만 거쳐 보여줬다.
 * 지금은 결제 확정 시점({@code PaymentService#confirm}/{@code PaymentWebhookService}의
 * Transaction.Paid 처리)에도 이 변환 결과를 {@code Order.paymentMethod}에 저장해 둔다 — 관리자
 * 화면은 여전히 (이 컬럼이 비어있는 과거 주문을 위해) 실시간 조회 폴백을 쓴다
 * ({@link PaymentMethodResolutionService} 참고).</p>
 */
public final class PaymentMethodLabelResolver {

    private PaymentMethodLabelResolver() {
    }

    public static String describe(PaymentMethod method) {
        if (method == null) return null;
        if (method instanceof PaymentMethodCard) return "카드";
        if (method instanceof PaymentMethodEasyPay easyPay) {
            return easyPay.getProvider() != null
                    ? "간편결제(" + easyPay.getProvider().getValue() + ")"
                    : "간편결제";
        }
        if (method instanceof PaymentMethodTransfer) return "계좌이체";
        if (method instanceof PaymentMethodVirtualAccount) return "가상계좌";
        if (method instanceof PaymentMethodMobile) return "휴대폰 소액결제";
        if (method instanceof PaymentMethodConvenienceStore) return "편의점 결제";
        if (method instanceof PaymentMethodGiftCertificate) return "상품권";
        if (method instanceof PaymentMethodCrypto) return "암호화폐";
        return "기타";
    }
}
