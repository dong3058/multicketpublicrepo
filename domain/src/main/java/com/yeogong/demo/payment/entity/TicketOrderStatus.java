package com.yeogong.demo.payment.entity;

import lombok.Getter;

/**
 * 티켓 구매 주문의 결제 상태.
 *
 * <pre>
 *  PENDING → SUCCESS : 결제 확인 성공
 *  PENDING → FAIL    : 결제 확인 실패 (재고 복원됨)
 *  SUCCESS → CANCEL  : 결제 취소 (재고 복원됨)
 * </pre>
 */
@Getter
public enum TicketOrderStatus {
    /** 주문 생성 완료, 결제 대기 중 */
    PENDING("결제대기"),
    /** 결제 확인 완료 */
    SUCCESS("결제완료"),
    /** 결제 실패 (재고 +1 복원) */
    FAIL("결제실패"),
    /** 결제 취소 (재고 +1 복원) */
    CANCEL("결제취소");

    private final String koreanName;

    TicketOrderStatus(String koreanName) {
        this.koreanName = koreanName;
    }
}
