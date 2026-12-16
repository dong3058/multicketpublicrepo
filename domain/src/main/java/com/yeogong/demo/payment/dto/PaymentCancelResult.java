package com.yeogong.demo.payment.dto;

import com.yeogong.demo.payment.entity.Order;

/**
 * 취소/실패 트랜잭션 결과 — Redis 재고 복원 시 필요한 ticketDateId와 복원 수량, 그리고 FCM 알림 발행에
 * 필요한 order(member/performance 참조)를 함께 담는다.
 */
public record PaymentCancelResult(Long ticketDateId, long restoredCount, Order order) {
    public PaymentCancelResult(Long ticketDateId, long restoredCount) {
        this(ticketDateId, restoredCount, null);
    }
}
