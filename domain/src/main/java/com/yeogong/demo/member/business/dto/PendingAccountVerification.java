package com.yeogong.demo.member.business.dto;

import com.yeogong.demo.payment.BankCode;

/**
 * 계좌인증(acctchk) STEP1 요청 시점에 Redis에 저장해두는 대기 세션 — mTxid를 키로, 콜백(STEP2
 * successUrl/failUrl)이 도착했을 때 원래 요청 내용을 복원하는 데 쓴다.
 *
 * <p>{@code TicketOrderCacheService}의 {@code order:purchase:{paymentId}} 패턴(서버가 세션 id를 생성해
 * Redis에 저장하고, 콜백 시점에 원자적 GET+DEL로 소비)을 그대로 모방했다 — task.md 4번 지시사항.</p>
 *
 * @param isUpdate 신규 제출(false)인지 기존 계좌 인증 수정(true)인지 — 콜백 시점에 다시 DB를 조회해
 *                 판별할 수도 있지만, STEP1 요청 시점의 판단을 그대로 보존해 콜백 처리 로직을 단순하게
 *                 유지한다(그 사이 동시에 다른 요청이 끼어들 여지는 낮지만, 있다면 애플리케이션 레벨
 *                 1:1 제약이 있는 {@code BusinessAuthRepository} 저장 시점에 걸러진다).
 */
public record PendingAccountVerification(
        Long memberId,
        String accountNumber,
        BankCode bankCode,
        String partnerName,
        String accountHolderName,
        String birthDate,
        boolean isUpdate
) {
}
