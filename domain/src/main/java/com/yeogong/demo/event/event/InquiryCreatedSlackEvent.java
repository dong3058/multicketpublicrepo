package com.yeogong.demo.event.event;

import com.yeogong.demo.inquiry.InquiryType;

import java.time.LocalDateTime;

/**
 * 문의(Inquiry) 생성 시 관리자 Slack 알림을 요청하는 outbox 이벤트.
 * {@code InquiryService.createWithWriter()}가 도메인 변경(Inquiry 저장)과 같은 트랜잭션 안에서
 * 적재하고, 실제 Slack 발송은 CDC → RabbitMQ를 거쳐 {@code RabbitMqManager}의 outbox 소비 로직이
 * 처리한다 — Slack 웹훅은 동기(blocking) HTTP 호출이라, 예전처럼 문의 생성 트랜잭션 안에서 직접
 * 호출하면 Slack 응답 지연/장애가 그대로 DB 커넥션을 붙잡고 있었다.
 */
public record InquiryCreatedSlackEvent(
        Long inquiryId,
        InquiryType inquiryType,
        String title,
        String writerNickName,
        String writerEmail,
        Long inquiryRefId,
        LocalDateTime createdAt
) {
}
