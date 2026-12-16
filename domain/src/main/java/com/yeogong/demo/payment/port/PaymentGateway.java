package com.yeogong.demo.payment.port;

import com.yeogong.demo.payment.dto.PaymentCancelRequest;

import java.time.Instant;

/**
 * PG(PortOne) 결제 조회·확정·취소.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code PaymentClientService}이다. 실패는
 * 구현체가 도메인 예외로 바꿔 던진다 — 결제건 없음 {@code PaymentRecordNotFoundException}, 이미 취소됨
 * {@code PaymentAlreadyCancelledException}, 승인 전 결제 {@code PaymentNotPaidException}, PG사 자체 오류
 * {@code PgProviderFailureException}, 그 외 {@code PaymentClientException}.</p>
 */
public interface PaymentGateway {

    PgPayment getPayment(String paymentId);

    /**
     * 결제를 확정한다.
     *
     * @return PG 기준 결제 완료 시각
     */
    Instant confirmPayment(String paymentId, String paymentToken, Long amount);

    /** 고객 요청에 의한 결제 취소. */
    void cancelPayment(PaymentCancelRequest request, Long amount, Long currentCancelableAmount,
                       String requesterEmail, String paymentId);

    /** 관리자가 회원을 대신해 실제 사유를 입력해 실행하는 결제 취소(환불). */
    void cancelPaymentAsAdmin(PaymentCancelRequest request, Long amount, Long currentCancelableAmount,
                              String requesterEmail, String paymentId);

    /** 검증 실패 등으로 시스템이 대신 취소하는 관리자 취소(배치 만료 처리 / confirm 금액 불일치 공용). */
    void cancelPaymentByAdmin(String paymentId, Long currentCancelableAmount);
}
