package com.yeogong.demo.payment.service;

/**
 * {@code Order.paymentMethod}(결제 확정 시점에 저장해 둔 {@code PaymentMethodLabelResolver} 결과
 * 라벨, 예: "카드")로부터 "환불 처리에 며칠 정도 걸리는지" 안내 문구를 반환하는 순수 매핑 함수
 * (task.md 3번 — 취소 예상 금액 조회/취소 완료 응답에 빠져 있던 "환불 처리 예상 기간" 필드용).
 *
 * <p>실제 결제수단 승인망(카드사·은행·PG)마다 실무 처리 기간이 다르다는 일반적인 안내를 그대로
 * 옮긴 것으로, 이 서비스가 PortOne/KG이니시스로부터 그 기간을 실시간으로 조회해 오는 것은 아니다 —
 * 사용자에게 "대략 이 정도 걸린다"를 미리 안내하는 참고용 문구다. {@code Order.paymentMethod}는
 * 카드사명(예: "신한카드")이나 신용/체크 구분까지는 저장하지 않고 {@code PaymentMethodLabelResolver}가
 * 만든 대분류 라벨("카드")까지만 남아 있어, 신용카드(3~5일)와 체크카드(2~5일)처럼 원래 세분화된
 * 기간은 하나로 합쳐(2~5일) 안내한다 — task.md에 "환불 수단은 order 객체로부터 뽑아내고 그로부터
 * 환불 처리 예상 기간을 안내하기만 한다"고 명시된 범위 제한.</p>
 */
public final class RefundPeriodGuideResolver {

    private RefundPeriodGuideResolver() {
    }

    /**
     * @param paymentMethodLabel {@code Order.getPaymentMethod()} 값 — {@code PaymentMethodLabelResolver#describe}가
     *                            만든 라벨("카드", "간편결제(kakaopay)" 등) 또는 무료 주문의 경우 {@code null}.
     * @return 사람이 읽는 환불 처리 예상 기간 안내 문구. 결제수단 자체가 없거나(무료 주문)
     *         기간 정보가 없는 결제수단(편의점 결제/상품권/암호화폐/기타)이면 {@code null}.
     */
    public static String describe(String paymentMethodLabel) {
        if (paymentMethodLabel == null) return null;

        if (paymentMethodLabel.equals("카드")) {
            return "2일 ~ 5일 — 카드사에서 결제 승인을 취소하는 기간이 필요합니다(신용카드 3~5일, " +
                    "체크카드는 연결된 본인 계좌로 2~5일 내 입금).";
        }
        if (paymentMethodLabel.startsWith("간편결제")) {
            return "당일 즉시 ~ 3일 — 포인트/머니 결제분은 즉시, 카드로 결제한 분은 카드사 기준" +
                    "환불 처리 기간이 적용됩니다.";
        }
        if (paymentMethodLabel.equals("계좌이체")) {
            return "1일 ~ 3일 — 결제했던 본인 계좌로 다시 입금됩니다.";
        }
        if (paymentMethodLabel.equals("가상계좌")) {
            return "1일 ~ 2일 — 환불 계좌 정보를 등록하면 해당 계좌로 송금됩니다.";
        }
        if (paymentMethodLabel.equals("휴대폰 소액결제")) {
            return "즉시 ~ 3일 — 당월 청구 취소는 통신 요금 청구서에서 즉시 ~ 2일 내 제외되고, " +
                    "이미 청구된 익월 환불은 등록한 계좌로 1일 ~ 3일 내 송금됩니다.";
        }
        // 편의점 결제/상품권/암호화폐/기타 — 결제수단별 처리 기간 안내 문구가 아직 정해지지 않아
        // 생략한다(task.md 3번, "생략도 가능" 범위).
        return null;
    }
}
