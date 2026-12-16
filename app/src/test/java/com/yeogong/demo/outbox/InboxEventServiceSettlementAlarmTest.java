package com.yeogong.demo.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.outbox.exception.InvalidInboxEventStatusTransitionException;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import com.yeogong.demo.outbox.port.OutboxEventRetrier;
import com.yeogong.demo.outbox.port.OutboxPort;
import com.yeogong.demo.outbox.service.InboxEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link InboxEventService} 이번 변경분 — 지급요청 inbox는 조회만 되고 재실행·확인 처리를 막으며, FCM 알림 2종은 재실행할 수 있다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("InboxEventService — 지급요청 재실행·확인 차단, 알림 재실행 허용")
class InboxEventServiceSettlementAlarmTest {

    @Mock private OutboxPort outboxPort;
    @Mock private OutboxEventRetrier retrier;

    private InboxEventService service;
    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new InboxEventService(outboxPort, new ObjectMapper(), retrier);
    }

    private void stubFailed(OutboxEventType type) {
        InboxEvent inboxEvent = new InboxEvent();
        ReflectionTestUtils.setField(inboxEvent, "id", 1L);
        ReflectionTestUtils.setField(inboxEvent, "eventId", eventId);
        ReflectionTestUtils.setField(inboxEvent, "eventType", type);
        ReflectionTestUtils.setField(inboxEvent, "payload", "{}");
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.FAILED);
        ReflectionTestUtils.setField(inboxEvent, "occurredAt", LocalDateTime.of(2026, 1, 1, 0, 0));
        when(outboxPort.findById(1L)).thenReturn(Optional.of(inboxEvent));
    }

    @Test
    @DisplayName("지급요청 FAILED 이벤트는 재실행을 거절하고 재실행 경로를 부르지 않는다")
    void settlementTransfer_retryRejected() {
        stubFailed(OutboxEventType.SETTLEMENT_TRANSFER);

        assertThatThrownBy(() -> service.retry(1L))
                .isInstanceOf(UnsupportedInboxEventRetryException.class)
                .hasMessageContaining("정산 관리");
        verifyNoInteractions(retrier);
    }

    @Test
    @DisplayName("지급요청 FAILED 이벤트는 확인 처리(IGNORED)도 거절한다")
    void settlementTransfer_acknowledgeRejected() {
        stubFailed(OutboxEventType.SETTLEMENT_TRANSFER);

        assertThatThrownBy(() -> service.acknowledge(1L))
                .isInstanceOf(InvalidInboxEventStatusTransitionException.class);
        verify(outboxPort, never()).ignoreIfStopped(any());
    }

    @ParameterizedTest
    @EnumSource(value = OutboxEventType.class, names = {"TICKET_NOTIFICATION", "PERFORMANCE_NOTICE_NOTIFICATION"})
    @DisplayName("FCM 알림 2종은 저장된 필드로 재실행을 위임한다")
    void alarmTypes_retryDelegated(OutboxEventType type) {
        stubFailed(type);

        service.retry(1L);

        ArgumentCaptor<OutboxCdcMessage> captor = ArgumentCaptor.forClass(OutboxCdcMessage.class);
        verify(retrier).retryOutboxEvent(captor.capture());
        assertThat(captor.getValue().eventId()).isEqualTo(eventId);
        assertThat(captor.getValue().eventType()).isEqualTo(type);
    }
}
