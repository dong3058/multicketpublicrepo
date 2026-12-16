package com.yeogong.demo.mail.domain;

import java.time.LocalDateTime;

/** 예매 성공·취소 안내 메일 본문 데이터. {@code amount}는 성공이면 결제액, 취소면 환불액이다. */
public record TicketMailData(String nickName, String performanceTitle, LocalDateTime showDateTime, long amount) {
}
