package com.yeogong.demo.outbox.dto;

import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEventType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Schema(description = "inbox 이벤트 목록 항목")
public class InboxEventListDto {

    @Schema(description = "inbox 이벤트 ID")
    private final Long id;
    @Schema(description = "outbox event_id (UUID)")
    private final UUID eventId;
    @Schema(description = "이벤트 타입")
    private final OutboxEventType eventType;
    @Schema(description = "처리 상태")
    private final InboxEventStatus status;
    @Schema(description = "outbox_event 발생 시각")
    private final LocalDateTime occurredAt;
    @Schema(description = "처리권 만료 시각 — RECEIVED인데 이 시각이 지났으면 처리 도중 멈춘 이벤트(재실행·확인 처리 대상)")
    private final LocalDateTime leaseUntil;

    private InboxEventListDto(InboxEvent inboxEvent) {
        this.id = inboxEvent.getId();
        this.eventId = inboxEvent.getEventId();
        this.eventType = inboxEvent.getEventType();
        this.status = inboxEvent.getStatus();
        this.occurredAt = inboxEvent.getOccurredAt();
        this.leaseUntil = inboxEvent.getLeaseUntil();
    }

    public static InboxEventListDto from(InboxEvent inboxEvent) {
        return new InboxEventListDto(inboxEvent);
    }
}
