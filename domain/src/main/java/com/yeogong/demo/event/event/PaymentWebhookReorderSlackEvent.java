package com.yeogong.demo.event.event;

import com.yeogong.demo.payment.entity.TicketOrderStatus;

import java.time.LocalDateTime;

/**
 * PortOne 웹훅 순서 역전이 의심될 때(주문은 이미 FAIL/CANCEL로 확정됐는데 PortOne은 결제 완료를 보고함)
 * 관리자 Slack 채널에 알리는 outbox 이벤트. {@code PaymentWebhookService}가 적재하고, 실제 Slack 발송은
 * CDC → RabbitMQ를 거쳐 {@code RabbitMqManager}의 outbox 소비 로직이 처리한다.
 *
 * @param orderId      순서 역전이 의심되는 주문
 * @param orderStatus  웹훅 도착 시점에 이미 확정돼 있던 주문 상태
 * @param webhookType  뒤늦게 도착한 웹훅 타입(예: {@code Transaction.Paid})
 * @param pgTimestamp  PortOne이 웹훅 본문 {@code timestamp}로 보낸 이벤트 발생 시각. Asia/Seoul 기준
 *                     {@code LocalDateTime} 문자열로 바꿔 싣고, 형식이 달라 파싱하지 못하면 원본 문자열,
 *                     값이 없으면 {@code null}이다 — 알림 자체는 이 값과 무관하게 나간다
 * @param detectedAt   서버가 순서 역전을 감지한 시각(Asia/Seoul)
 */
public record PaymentWebhookReorderSlackEvent(
        Long orderId,
        TicketOrderStatus orderStatus,
        String webhookType,
        String pgTimestamp,
        LocalDateTime detectedAt
) {
}
