package com.yeogong.demo.payment;

import java.util.UUID;

/**
 * PortOne에 넘기는 paymentId를 생성한다.
 *
 * <p>UUID에서 "-"를 제거한 32자리 16진수 문자열의 불투명(opaque) 값이다 — orderId(auto-increment PK,
 * 예측 가능)로부터 역산할 수 없으므로, 주문 생성 시 이 값을 만들어 {@code Order.paymentKey}에 저장해두고
 * 클라이언트에도 이 값만 노출한다(주문 확인/취소/현금영수증 조회 등 모든 사용자 대면 API는 orderId가 아니라
 * 이 paymentId를 식별자로 받는다). 이후 PortOne 쪽으로 나가는 모든 호출도 그 저장된 값을 그대로 쓴다.
 * 웹훅으로 되돌아온 paymentId는 {@code OrderRepository.findOrderIdByPaymentKey(String)}로 역조회해서
 * orderId를 알아낸다.</p>
 */
public final class PaymentIdGenerator {

    private PaymentIdGenerator() {
    }

    public static String generate() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
