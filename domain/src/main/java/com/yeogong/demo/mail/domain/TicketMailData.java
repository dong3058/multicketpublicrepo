package com.yeogong.demo.mail.domain;

import java.time.LocalDateTime;

/**
 * 예매 성공·취소 안내 메일 본문 데이터. {@code amount}는 성공이면 결제액, 취소면 환불액이다.
 * 나머지 필드의 뜻은 {@link com.yeogong.demo.event.event.TicketMailEvent}와 같고, 옛 payload에서 온 경우 null일 수 있다.
 */
public record TicketMailData(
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
