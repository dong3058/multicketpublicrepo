package com.yeogong.demo.payment.port;

import java.time.Instant;

/**
 * PG(PortOne)에서 조회한 결제건 — 도메인이 쓰는 필드만 담는다.
 *
 * <p>PortOne SDK의 {@code Payment} 하위 타입(PaidPayment/CancelledPayment/PartialCancelledPayment 등)을
 * infra 모듈이 이 레코드로 바꿔 넘긴다. 상태별로 없는 값은 null이다.</p>
 *
 * @param status          결제 상태
 * @param pgTypeName      PortOne 응답의 실제 타입 이름(로그용, 예: "ReadyPayment")
 * @param totalAmount     결제 총액 — PAID일 때만 채운다
 * @param paidAt          결제 완료 시각 — PAID일 때만 채운다
 * @param cancelledAt     취소 시각 — CANCELLED/PARTIAL_CANCELLED일 때만 채운다
 * @param cancelledAmount 취소된 금액 — CANCELLED/PARTIAL_CANCELLED일 때만 채운다
 * @param receiptUrl      현금영수증 URL — PAID/CANCELLED/PARTIAL_CANCELLED이면서 발급된 경우만
 * @param methodLabel     결제수단 한글 라벨(예: "카드", "간편결제(KAKAOPAY)") — PortOne이 결제수단을 알려준 경우만
 */
public record PgPayment(
        Status status,
        String pgTypeName,
        Long totalAmount,
        Instant paidAt,
        Instant cancelledAt,
        Long cancelledAmount,
        String receiptUrl,
        String methodLabel
) {

    public enum Status {
        PAID,
        CANCELLED,
        PARTIAL_CANCELLED,
        /** READY/PENDING/FAILED 등 위 세 상태가 아닌 결제건 */
        OTHER
    }

    /** 전체 취소(CANCELLED) 또는 부분 취소(PARTIAL_CANCELLED) 상태인지. */
    public boolean isCancelled() {
        return status == Status.CANCELLED || status == Status.PARTIAL_CANCELLED;
    }
}
