package com.yeogong.demo.payment;

import com.yeogong.demo.payment.port.PgPayment;

import java.time.Instant;

/**
 * 테스트용 {@link PgPayment} — PG(PortOne) 결제 조회 결과를 상태별로 만든다.
 *
 * <p>예전 테스트는 PortOne SDK 타입(PaidPayment/CancelledPayment/PartialCancelledPayment)을 목으로 만들었는데,
 * 도메인이 SDK 대신 {@link PgPayment}를 받게 되면서 이 픽스처로 바꿨다.</p>
 */
public final class PgPaymentFixtures {

    private PgPaymentFixtures() {
    }

    public static PgPayment paid(long totalAmount) {
        return paid(totalAmount, null);
    }

    public static PgPayment paid(long totalAmount, String methodLabel) {
        return new PgPayment(PgPayment.Status.PAID, "PaidPayment", totalAmount, Instant.now(),
                null, null, null, methodLabel);
    }

    public static PgPayment paidWithReceipt(String receiptUrl) {
        return new PgPayment(PgPayment.Status.PAID, "PaidPayment", 0L, Instant.now(),
                null, null, receiptUrl, null);
    }

    public static PgPayment cancelled(long cancelledAmount) {
        return new PgPayment(PgPayment.Status.CANCELLED, "CancelledPayment", null, null,
                Instant.now(), cancelledAmount, null, null);
    }

    public static PgPayment cancelled() {
        return cancelled(0L);
    }

    public static PgPayment partialCancelled(long cancelledAmount) {
        return new PgPayment(PgPayment.Status.PARTIAL_CANCELLED, "PartialCancelledPayment", null, null,
                Instant.now(), cancelledAmount, null, null);
    }

    public static PgPayment partialCancelled() {
        return partialCancelled(0L);
    }

    /** PAID/CANCELLED/PARTIAL_CANCELLED가 아닌 결제건(READY/FAILED 등). */
    public static PgPayment other(String pgTypeName) {
        return new PgPayment(PgPayment.Status.OTHER, pgTypeName, null, null, null, null, null, null);
    }
}
