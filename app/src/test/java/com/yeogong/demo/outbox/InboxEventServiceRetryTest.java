package com.yeogong.demo.outbox;

import com.yeogong.demo.outbox.port.OutboxPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.config.mq.RabbitMqManager;
import com.yeogong.demo.outbox.exception.InvalidInboxEventStatusTransitionException;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import com.yeogong.demo.outbox.service.InboxEventService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link InboxEventService#retry}/{@link InboxEventService#acknowledge}의 판단 로직(FAILED 상태
 * 가드, 재실행 허용 타입 가드, OutboxCdcMessage 재구성)만 검증한다. 재실행 시 각 타입이 실제로
 * 어떤 협력 서비스를 호출하는지(processByType의 스위치 본문)는
 * {@code RabbitMqManagerTest#retryOutboxEvent...}가 담당한다 — 여기서는 RabbitMqManager를 mock해
 * "올바른 메시지로 retryOutboxEvent를 호출했는가"만 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("InboxEventService — retry/acknowledge")
class InboxEventServiceRetryTest {

    @Mock private OutboxPort outboxPort;
    @Mock private RabbitMqManager rabbitMqManager;

    private InboxEventService inboxEventService;

    private final UUID eventId = UUID.randomUUID();
    private final LocalDateTime occurredAt = LocalDateTime.of(2026, 1, 1, 0, 0);

    private InboxEvent failedEvent(OutboxEventType eventType) {
        InboxEvent inboxEvent = new InboxEvent();
        ReflectionTestUtils.setField(inboxEvent, "id", 1L);
        ReflectionTestUtils.setField(inboxEvent, "eventId", eventId);
        ReflectionTestUtils.setField(inboxEvent, "eventType", eventType);
        ReflectionTestUtils.setField(inboxEvent, "payload", "{\"key\":\"value\"}");
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.FAILED);
        ReflectionTestUtils.setField(inboxEvent, "occurredAt", occurredAt);
        return inboxEvent;
    }

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        inboxEventService = new InboxEventService(
                outboxPort, new ObjectMapper(), rabbitMqManager);
    }

    @Nested
    @DisplayName("retry — 재실행 허용 타입")
    class RetrySafeTypeTests {

        @ParameterizedTest
        @EnumSource(value = OutboxEventType.class, names = {
                "MEMBER_UPDATE", "MEMBER_DELETE", "R2_OBJECT_UPLOAD",
                "MAINTENANCE_REDIS_EVICT", "INQUIRY_CREATED_SLACK",
                "PERFORMANCE_DETAIL_CACHE_EVICT", "URGENT_NOTICE_CACHE_EVICT", "PERFORMANCE_AUTOCOMPLETE_SYNC",
                "PLATFORM_PARTNER_REGISTER", "PLATFORM_PARTNER_UPDATE",
                "PAYMENT_WEBHOOK_REORDER_SLACK",
                "TICKET_NOTIFICATION", "PERFORMANCE_NOTICE_NOTIFICATION",
                "USER_LOG", "USER_LOG_BATCH"})
        @DisplayName("허용된 타입은 저장된 필드로 OutboxCdcMessage를 재구성해 rabbitMqManager.retryOutboxEvent를 호출한다")
        void retry_safeType_delegatesToRabbitMqManager(OutboxEventType eventType) {
            InboxEvent inboxEvent = failedEvent(eventType);
            when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));

            inboxEventService.retry(1L);

            ArgumentCaptor<OutboxCdcMessage> captor = ArgumentCaptor.forClass(OutboxCdcMessage.class);
            verify(rabbitMqManager).retryOutboxEvent(captor.capture());
            OutboxCdcMessage message = captor.getValue();
            assertThat(message.eventId()).isEqualTo(eventId);
            assertThat(message.eventType()).isEqualTo(eventType);
            assertThat(message.payload()).isEqualTo("{\"key\":\"value\"}");
            assertThat(message.occurredAt()).isEqualTo(occurredAt);
        }
    }

    @Nested
    @DisplayName("retry — 재실행 비허용 타입")
    class RetryUnsafeTypeTests {

        @ParameterizedTest
        @EnumSource(value = OutboxEventType.class, names = {
                "MEMBER_REJECTED_MAIL", "TICKET_MAIL",
                "PLATFORM_PARTNER_CONTACT_SYNC", "SETTLEMENT_TRANSFER"})
        @DisplayName("허용되지 않은 타입은 rabbitMqManager 호출 없이 거부된다")
        void retry_unsafeType_throwsWithoutDelegating(OutboxEventType eventType) {
            InboxEvent inboxEvent = failedEvent(eventType);
            when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));

            assertThatThrownBy(() -> inboxEventService.retry(1L))
                    .isInstanceOf(UnsupportedInboxEventRetryException.class);

            verifyNoInteractions(rabbitMqManager);
        }
    }

    @Test
    @DisplayName("이미 끝난(DONE) 이벤트는 재실행 허용 타입이어도 rabbitMqManager 호출 없이 거부된다")
    void retry_notFailed_throwsWithoutDelegating() {
        InboxEvent inboxEvent = failedEvent(OutboxEventType.MEMBER_UPDATE);
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.DONE);
        when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));

        assertThatThrownBy(() -> inboxEventService.retry(1L))
                .isInstanceOf(UnsupportedInboxEventRetryException.class);

        verifyNoInteractions(rabbitMqManager);
    }

    @Test
    @DisplayName("존재하지 않는 id는 IllegalArgumentException을 던진다")
    void retry_notFound_throws() {
        when(outboxPort.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inboxEventService.retry(999L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("999");
        verifyNoInteractions(rabbitMqManager);
    }

    @Test
    @DisplayName("acknowledge — FAILED 상태의 이벤트는 IGNORED 변경 쿼리를 호출한다")
    void acknowledge_failed_movesToIgnored() {
        InboxEvent inboxEvent = failedEvent(OutboxEventType.USER_LOG);
        when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));
        when(outboxPort.ignoreIfStopped(1L)).thenReturn(true);

        inboxEventService.acknowledge(1L);

        verify(outboxPort).ignoreIfStopped(1L);
    }

    @Test
    @DisplayName("acknowledge — 처리권이 남은 RECEIVED(처리 중)면 변경되지 않아 예외를 던진다")
    void acknowledge_receivedInProgress_throws() {
        InboxEvent inboxEvent = failedEvent(OutboxEventType.TICKET_MAIL);
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.RECEIVED);
        when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));
        when(outboxPort.ignoreIfStopped(1L)).thenReturn(false);

        assertThatThrownBy(() -> inboxEventService.acknowledge(1L))
                .isInstanceOf(InvalidInboxEventStatusTransitionException.class);
    }

    @Test
    @DisplayName("retry — RECEIVED(처리 도중 멈춘 이벤트 후보)도 재실행을 위임한다(처리권 만료 여부는 처리권 획득에서 판단)")
    void retry_received_delegates() {
        InboxEvent inboxEvent = failedEvent(OutboxEventType.MEMBER_DELETE);
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.RECEIVED);
        when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));

        inboxEventService.retry(1L);

        verify(rabbitMqManager).retryOutboxEvent(org.mockito.ArgumentMatchers.any(OutboxCdcMessage.class));
    }

    @Test
    @DisplayName("acknowledge — FAILED가 아닌 이벤트는 예외를 던진다")
    void acknowledge_notFailed_throws() {
        InboxEvent inboxEvent = failedEvent(OutboxEventType.USER_LOG);
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.DONE);
        when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));

        assertThatThrownBy(() -> inboxEventService.acknowledge(1L))
                .isInstanceOf(InvalidInboxEventStatusTransitionException.class);
    }
}
