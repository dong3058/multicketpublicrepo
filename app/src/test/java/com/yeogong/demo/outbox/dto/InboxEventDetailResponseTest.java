package com.yeogong.demo.outbox.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("InboxEventDetailResponse — payload 파싱")
class InboxEventDetailResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private InboxEvent inboxEventWithPayload(String payload) {
        InboxEvent inboxEvent = new InboxEvent();
        ReflectionTestUtils.setField(inboxEvent, "eventType", OutboxEventType.MEMBER_DELETE);
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.FAILED);
        ReflectionTestUtils.setField(inboxEvent, "failureReason", "reason");
        ReflectionTestUtils.setField(inboxEvent, "payload", payload);
        return inboxEvent;
    }

    @Test
    @DisplayName("유효한 JSON payload는 객체 노드로 파싱된다")
    void validJsonPayload_parsesToObjectNode() {
        InboxEvent inboxEvent = inboxEventWithPayload("{\"memberId\":1,\"type\":\"DELETE\"}");

        InboxEventDetailResponse response = InboxEventDetailResponse.of(inboxEvent, objectMapper);

        JsonNode payload = response.getPayload();
        assertThat(payload.isObject()).isTrue();
        assertThat(payload.get("memberId").asLong()).isEqualTo(1L);
        assertThat(payload.get("type").asText()).isEqualTo("DELETE");
    }

    @Test
    @DisplayName("JSON으로 파싱할 수 없는 payload는 원본 문자열을 담은 텍스트 노드로 반환된다")
    void invalidJsonPayload_fallsBackToTextNode() {
        String raw = "this is not json";
        InboxEvent inboxEvent = inboxEventWithPayload(raw);

        InboxEventDetailResponse response = InboxEventDetailResponse.of(inboxEvent, objectMapper);

        JsonNode payload = response.getPayload();
        assertThat(payload.isTextual()).isTrue();
        assertThat(payload.asText()).isEqualTo(raw);
    }

    @Test
    @DisplayName("payload가 null이면 응답 payload도 null이다")
    void nullPayload_returnsNull() {
        InboxEvent inboxEvent = inboxEventWithPayload(null);

        InboxEventDetailResponse response = InboxEventDetailResponse.of(inboxEvent, objectMapper);

        assertThat(response.getPayload()).isNull();
    }
}
