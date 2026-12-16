package com.yeogong.demo.payment.entity;

/**
 * {@link TicketOrderStatus} 상태 전이를 일으키는 이벤트.
 *
 * <p>확정 전(PENDING) 취소는 별도 CANCEL 이벤트를 두지 않고 CONFIRM_FAIL로 처리한다 — 결제가 실제로
 * 확정된 적이 없으므로 "취소"가 아니라 "실패"로 기록하는 기존 설계를 그대로 따른다
 * ({@code PaymentTransactionService#confirmFail}, webhook Transaction.Cancelled의 PENDING 분기 참고).</p>
 */
public enum OrderEvent {
    /** PENDING → SUCCESS : 결제 금액 검증 통과 */
    CONFIRM_SUCCESS,
    /** PENDING → FAIL : 결제 금액 불일치 / 15분초과 배치정리 / 확정 전 PortOne 취소 */
    CONFIRM_FAIL,
    /** SUCCESS → CANCEL : 고객 취소 요청 또는 PortOne 취소 웹훅 확정 */
    CANCEL
}
