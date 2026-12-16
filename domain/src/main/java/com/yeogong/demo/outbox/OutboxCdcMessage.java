package com.yeogong.demo.outbox;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * CDC(Debezium)가 outbox_event row 캡처 결과를 RabbitMQ({@code outboxEventQueue})로 발행할 때 쓰는
 * wire format. {@code eventId}는 outbox_event.event_id를 그대로 실어 나르며, 소비측
 * {@link InboxEventRepository#tryBeginProcessing}의 중복 실행 방지 키로 그대로 재사용된다.
 * {@link InboxEventService#retry}가 저장된 inbox_event row로부터 이 레코드를 재구성해 재실행할 때도
 * 그대로 쓰인다.
 */
public record OutboxCdcMessage(
        UUID eventId,
        OutboxEventType eventType,
        String payload,
        LocalDateTime occurredAt
) {
}
