package com.yeogong.demo.outbox.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEventType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Schema(description = "inbox 이벤트 상세 조회 응답")
public class InboxEventDetailResponse {

    @Schema(description = "inbox 이벤트 ID")
    private final Long id;
    @Schema(description = "outbox event_id (UUID)")
    private final UUID eventId;
    @Schema(description = "이벤트 타입")
    private final OutboxEventType eventType;
    @Schema(description = "처리 상태")
    private final InboxEventStatus status;
    @Schema(description = "실패 사유 (FAILED가 아니면 null)")
    private final String failureReason;
    @Schema(description = "outbox_event 발생 시각")
    private final LocalDateTime occurredAt;
    @Schema(description = "DB 저장 시각")
    private final LocalDateTime createDate;
    @Schema(description = "처리권 만료 시각 — RECEIVED인데 이 시각이 지났으면 처리 도중 멈춘 이벤트(재실행·확인 처리 대상)")
    private final LocalDateTime leaseUntil;

    @Schema(description = "원본 이벤트 페이로드 — JSON으로 파싱 가능하면 객체로, 아니면 문자열 그대로 반환")
    private final JsonNode payload;

    private InboxEventDetailResponse(InboxEvent inboxEvent, JsonNode payload) {
        this.id = inboxEvent.getId();
        this.eventId = inboxEvent.getEventId();
        this.eventType = inboxEvent.getEventType();
        this.status = inboxEvent.getStatus();
        this.failureReason = inboxEvent.getFailureReason();
        this.occurredAt = inboxEvent.getOccurredAt();
        this.createDate = inboxEvent.getCreateDate();
        this.leaseUntil = inboxEvent.getLeaseUntil();
        this.payload = payload;
    }

    public static InboxEventDetailResponse of(InboxEvent inboxEvent, ObjectMapper objectMapper) {
        return new InboxEventDetailResponse(inboxEvent, parsePayload(inboxEvent.getPayload(), objectMapper));
    }

    private static JsonNode parsePayload(String payload, ObjectMapper objectMapper) {
        if (payload == null) return null;
        try {
            return objectMapper.readTree(payload);
        } catch (Exception e) {
            return new TextNode(payload);
        }
    }
}
