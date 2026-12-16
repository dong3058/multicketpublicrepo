package com.yeogong.demo.outbox;

import com.yeogong.demo.config.mq.MqConstants;
import com.yeogong.demo.outbox.cdc.OutboxPollingScheduler;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link OutboxPollingScheduler} — 임시(task.md, fix/cdcToDataPollingTemp) CDC 대체 폴링 발행
 * 오케스트레이션. 과거 {@code OutboxPollingTasklet}이 Spring Batch Job/Step 안에서 맡던 역할을 이
 * 메서드 하나가 그대로 겸하므로, 검증 대상도 동일하게 "미발행 row를 조회해 각각 올바른 wire
 * format으로 발행하고 발행 표시를 남기는가"다 — {@code RabbitTemplate} 발행 자체(브로커 동작)는
 * {@code OutboxEventPublisherTest}와 같은 이유로 Mockito로 대체한다. 실제 큐 배선/브로커 동작은
 * {@code OutboxCdcEngine}과 마찬가지로 자동화 테스트 대상에서 제외한다(docs/OUTBOX_CDC_FLOW_DEV.md 참고).
 */
@ExtendWith(MockitoExtension.class)
class OutboxPollingSchedulerTest {

    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private RabbitTemplate rabbitTemplate;

    private OutboxPollingScheduler scheduler;

    private OutboxEvent stubEvent(UUID eventId, String payload) {
        OutboxEvent event = OutboxEvent.builder()
                .eventId(eventId)
                .eventType(OutboxEventType.MEMBER_UPDATE)
                .payload(payload)
                .build();
        assertThat(event.getPublishedAt()).isNull();
        return event;
    }

    @Test
    @DisplayName("미발행 row 각각을 이벤트 타입별 큐로 발행하고 publishedAt을 채운다")
    void run_publishesEachUnpublishedEvent_andMarksPublished() {
        scheduler = new OutboxPollingScheduler(outboxEventRepository, rabbitTemplate);
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        OutboxEvent first = stubEvent(firstId, "{\"a\":1}");
        OutboxEvent second = stubEvent(secondId, "{\"a\":2}");
        when(outboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(List.of(first, second));

        scheduler.runOutboxPollingJob();

        ArgumentCaptor<OutboxCdcMessage> captor = ArgumentCaptor.forClass(OutboxCdcMessage.class);
        verify(rabbitTemplate, times(2))
                .convertAndSend(eq(MqConstants.OUTBOX_EVENT_EXCHANGE), eq(MqConstants.outboxQueueName(OutboxEventType.MEMBER_UPDATE)),
                        captor.capture(), any(MessagePostProcessor.class));
        assertThat(captor.getAllValues())
                .extracting(OutboxCdcMessage::eventId)
                .containsExactly(firstId, secondId);
        assertThat(first.getPublishedAt()).isNotNull();
        assertThat(second.getPublishedAt()).isNotNull();
    }

    @Test
    @DisplayName("wire format(OutboxCdcMessage)에 eventType/payload/occurredAt을 그대로 싣는다")
    void run_buildsMessageWithSourceFields() {
        scheduler = new OutboxPollingScheduler(outboxEventRepository, rabbitTemplate);
        UUID eventId = UUID.randomUUID();
        OutboxEvent event = stubEvent(eventId, "{\"a\":1}");
        LocalDateTime occurredAt = event.getOccurredAt();
        when(outboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(List.of(event));

        scheduler.runOutboxPollingJob();

        ArgumentCaptor<OutboxCdcMessage> captor = ArgumentCaptor.forClass(OutboxCdcMessage.class);
        verify(rabbitTemplate).convertAndSend(any(String.class), any(String.class), captor.capture(), any(MessagePostProcessor.class));
        OutboxCdcMessage message = captor.getValue();
        assertThat(message.eventType()).isEqualTo(OutboxEventType.MEMBER_UPDATE);
        assertThat(message.payload()).isEqualTo("{\"a\":1}");
        assertThat(message.occurredAt()).isEqualTo(occurredAt);
    }

    @Test
    @DisplayName("미발행 row가 없으면 아무것도 발행하지 않고 끝낸다")
    void run_noUnpublished_doesNothing() {
        scheduler = new OutboxPollingScheduler(outboxEventRepository, rabbitTemplate);
        when(outboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(List.of());

        scheduler.runOutboxPollingJob();

        verifyNoInteractions(rabbitTemplate);
    }

    @Test
    @DisplayName("배치 중간에 발행이 실패하면 예외를 그대로 던져 트랜잭션 롤백을 유도한다")
    void run_publishFailsMidBatch_propagatesException() {
        scheduler = new OutboxPollingScheduler(outboxEventRepository, rabbitTemplate);
        OutboxEvent first = stubEvent(UUID.randomUUID(), "{\"a\":1}");
        OutboxEvent second = stubEvent(UUID.randomUUID(), "{\"a\":2}");
        when(outboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(List.of(first, second));
        doThrow(new AmqpException("연결 끊김"))
                .when(rabbitTemplate).convertAndSend(any(String.class), any(String.class), any(OutboxCdcMessage.class),
                        any(MessagePostProcessor.class));

        assertThatThrownBy(() -> scheduler.runOutboxPollingJob()).isInstanceOf(AmqpException.class);

        assertThat(first.getPublishedAt()).isNull();
    }

    @Test
    @DisplayName("발행 메시지 헤더에 이벤트 id(biz-id)와 타입(event-type)을 문자열로 싣는다 — DLQ가 본문 없이 inbox 행을 찾는다")
    void run_setsBizIdAndEventTypeHeaders() throws Exception {
        scheduler = new OutboxPollingScheduler(outboxEventRepository, rabbitTemplate);
        UUID eventId = UUID.randomUUID();
        OutboxEvent event = stubEvent(eventId, "{\"a\":1}");
        when(outboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(List.of(event));

        scheduler.runOutboxPollingJob();

        ArgumentCaptor<MessagePostProcessor> captor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbitTemplate).convertAndSend(any(String.class), any(String.class), any(OutboxCdcMessage.class), captor.capture());
        Message processed = captor.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        assertThat(processed.getMessageProperties().getHeaders())
                .containsEntry(MqConstants.BIZ_ID_HEADER, eventId.toString())
                .containsEntry(MqConstants.EVENT_TYPE_HEADER, OutboxEventType.MEMBER_UPDATE.name());
    }

    @Test
    @DisplayName("이벤트마다 자기 id를 헤더에 싣는다 — 여러 건을 발행해도 헤더가 섞이지 않는다")
    void run_eachMessageCarriesOwnBizId() throws Exception {
        scheduler = new OutboxPollingScheduler(outboxEventRepository, rabbitTemplate);
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        when(outboxEventRepository.findByPublishedAtIsNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(List.of(stubEvent(firstId, "{\"a\":1}"), stubEvent(secondId, "{\"a\":2}")));

        scheduler.runOutboxPollingJob();

        ArgumentCaptor<MessagePostProcessor> captor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbitTemplate, times(2))
                .convertAndSend(any(String.class), any(String.class), any(OutboxCdcMessage.class), captor.capture());
        List<Object> bizIds = new java.util.ArrayList<>();
        for (MessagePostProcessor processor : captor.getAllValues()) {
            Message processed = processor.postProcessMessage(new Message(new byte[0], new MessageProperties()));
            bizIds.add(processed.getMessageProperties().getHeaders().get(MqConstants.BIZ_ID_HEADER));
        }
        assertThat(bizIds).containsExactly(firstId.toString(), secondId.toString());
    }
}
