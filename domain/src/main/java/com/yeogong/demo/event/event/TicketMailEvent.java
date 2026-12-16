package com.yeogong.demo.event.event;

import com.yeogong.demo.mail.domain.EmailType;

import java.time.LocalDateTime;

/**
 * 예매 성공·취소 안내 메일 outbox 이벤트. 이메일 알림 수신을 끈 회원은 적재 자체를 하지 않는다
 * ({@code PaymentTransactionService}). MQ 컨슈머 스레드에서 지연 로딩이 터지지 않도록 원시 값만 담는다.
 */
public record TicketMailEvent(
        EmailType mailType,
        String email,
        String nickName,
        String performanceTitle,
        LocalDateTime showDateTime,
        long amount
) {
}
