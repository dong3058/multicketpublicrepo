package com.yeogong.demo.outbox;

import com.yeogong.demo.outbox.port.OutboxPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link OutboxEventPublisher} — ApplicationEventPublisher.publishEvent(...) 자리를 대신하는 발행 창구. */
@ExtendWith(MockitoExtension.class)
class OutboxEventPublisherTest {

    @Mock private OutboxPort outboxPort;
    @Mock private ObjectMapper objectMapper;

    @InjectMocks private OutboxEventPublisher outboxEventPublisher;

    private record SamplePayload(Long id) {}

    @Test
    @DisplayName("payload를 JSON으로 직렬화해 eventType/eventId와 함께 outbox_event에 저장한다")
    void publish_serializesAndSaves() throws Exception {
        SamplePayload payload = new SamplePayload(1L);
        when(objectMapper.writeValueAsString(payload)).thenReturn("{\"id\":1}");

        outboxEventPublisher.publish(OutboxEventType.MEMBER_UPDATE, payload);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxPort).save(captor.capture());
        assertThat(captor.getValue().getEventType()).isEqualTo(OutboxEventType.MEMBER_UPDATE);
        assertThat(captor.getValue().getPayload()).isEqualTo("{\"id\":1}");
        assertThat(captor.getValue().getEventId()).isNotNull();
    }

    @Test
    @DisplayName("직렬화에 실패하면 저장을 시도하지 않고 예외를 던진다")
    void publish_serializationFails_throwsAndDoesNotSave() throws Exception {
        SamplePayload payload = new SamplePayload(1L);
        when(objectMapper.writeValueAsString(payload)).thenThrow(new RuntimeException("직렬화 실패"));

        assertThatThrownBy(() -> outboxEventPublisher.publish(OutboxEventType.MEMBER_UPDATE, payload))
                .isInstanceOf(IllegalStateException.class);

        verify(outboxPort, never()).save(any());
    }
}
