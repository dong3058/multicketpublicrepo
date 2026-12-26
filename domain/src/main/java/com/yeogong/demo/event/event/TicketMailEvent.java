package com.yeogong.demo.event.event;

import com.yeogong.demo.mail.domain.EmailType;

import java.time.LocalDateTime;

/**
 * 예매 성공·취소 안내 메일 outbox 이벤트. 이메일 알림 수신을 끈 회원은 적재 자체를 하지 않는다
 * ({@code PaymentTransactionService}). MQ 컨슈머 스레드에서 지연 로딩이 터지지 않도록 원시 값만 담는다.
 *
 * <p>{@code amount}는 성공 메일이면 결제액, 취소 메일이면 환불액이다. {@code reservationNumber} 이후 필드는 메일 양식을
 * 바꾸면서 추가됐다 — 그 전에 적재된 payload에는 없으므로 역직렬화하면 null이 되고, 메일 템플릿이 "-"로 대신 보여 준다.
 * 그래서 숫자 필드도 null을 담을 수 있게 박싱 타입으로 둔다.</p>
 *
 * @param reservationNumber 예매번호 — 사용자·관리자 화면과 같은 PortOne 결제 ID(paymentKey)
 * @param occurredAt        성공 메일은 결제 시각, 취소 메일은 취소 시각
 * @param discountName      주문 당시 적용 할인 이름 스냅샷. 할인 없이 산 주문은 null
 * @param originalAmount    상품 금액(구매 로그의 단가 × 원래 매수 합)
 * @param paidAmount        취소 전 실제 결제 금액(할인 적용 후)
 */
public record TicketMailEvent(
        EmailType mailType,
        String email,
        String nickName,
        String performanceTitle,
        LocalDateTime showDateTime,
        long amount,
        String reservationNumber,
        String buyerName,
        String venueName,
        Long ticketCount,
        String discountName,
        String paymentMethod,
        LocalDateTime occurredAt,
        Long originalAmount,
        Long discountAmount,
        Long paidAmount
) {
}
