package com.yeogong.demo.config.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.service.MemberOAuthUnlinkService;
import com.yeogong.demo.member.service.MemberWithdrawalCleanupService;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.payment.service.PlatformPartnerClientService;
import com.yeogong.demo.performance.service.PerformanceAutoCompleteSyncService;
import com.yeogong.demo.performance.service.PerformanceDetailCacheService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.s3file.service.S3Service;
import com.yeogong.demo.settlement.exception.SettlementTransferRejectedException;
import com.yeogong.demo.settlement.service.SettlementTransferService;
import com.yeogong.demo.slack.SlackService;
import com.yeogong.demo.userlog.repository.UserLogJdbcRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.mockito.InOrder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RabbitMqManager}의 이번 변경분 — 지급요청 실패는 재시도 없이 DLQ로, DLQ 도착 시 inbox·정산을 FAILED로 확정,
 * 알림의 옛 payload(수신자 없음)는 기록 없이 처리권만 잡고 발송을 건너뛴다. 협력 객체 호출만 보므로 mock으로 둔다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RabbitMqManager — 지급요청 DLQ·알림 옛 payload")
class RabbitMqManagerSettlementAlarmTest {

    @Mock private CachingConnectionFactory connectionFactory;
    @Mock private RabbitAdmin rabbitAdmin;
    @Mock private ObjectMapper objectMapper;
    @Mock private RetryOperationsInterceptor batchRetryOperationsInterceptor;
    @Mock private FcmNotificationSender fcmNotificationSender;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private PerformanceUpdateService performanceUpdateService;
    @Mock private MemberOAuthUnlinkService memberOAuthUnlinkService;
    @Mock private MemberWithdrawalCleanupService memberWithdrawalCleanupService;
    @Mock private PlatformPartnerClientService platformPartnerClientService;
    @Mock private S3Service s3Service;
    @Mock private UserLogJdbcRepository userLogJdbcRepository;
    @Mock private MailService mailService;
    @Mock private InboxEventRepository inboxEventRepository;
    @Mock private BusinessAuthService businessAuthService;
    @Mock private SlackService slackService;
    @Mock private PerformanceDetailCacheService performanceDetailCacheService;
    @Mock private MaintenanceCacheService maintenanceCacheService;
    @Mock private NoticeRedisService noticeRedisService;
    @Mock private PerformanceAutoCompleteSyncService performanceAutoCompleteSyncService;
    @Mock private SettlementTransferService settlementTransferService;
    @Mock private PlatformTransactionManager transactionManager;

    @InjectMocks private RabbitMqManager rabbitMqManager;

    private static final String REQUEST_ID = "req-1";

    private OutboxCdcMessage settlementMessage(SettlementTransferEvent event) throws IOException {
        OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.SETTLEMENT_TRANSFER,
                "{\"raw\":\"" + UUID.randomUUID() + "\"}", LocalDateTime.now());
        when(objectMapper.readValue(message.payload(), SettlementTransferEvent.class)).thenReturn(event);
        return message;
    }

    @Nested
    @DisplayName("지급요청(SETTLEMENT_TRANSFER) 처리")
    class SettlementTransfer {

        @Test
        @DisplayName("이니시스 거절로 실패하면 FAILED를 남기고 재시도 없이 DLQ로 보내는 예외(AmqpRejectAndDontRequeueException)를 던진다")
        void rejected_throwsDontRequeue() throws IOException {
            OutboxCdcMessage message = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            when(inboxEventRepository.tryBeginProcessing(message.eventId(), message.eventType(), message.payload(),
                    message.occurredAt())).thenReturn(true);
            doThrow(new SettlementTransferRejectedException("지급요청 거절: code=EH01"))
                    .when(settlementTransferService).processTransfer(42L, REQUEST_ID);

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(message)))
                    .isInstanceOf(AmqpRejectAndDontRequeueException.class)
                    .hasCauseInstanceOf(SettlementTransferRejectedException.class);

            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(any());
        }

        @Test
        @DisplayName("통신 오류도 같은 방식으로 재시도 없이 DLQ로 보낸다")
        void communicationError_throwsDontRequeue() throws IOException {
            OutboxCdcMessage message = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            when(inboxEventRepository.tryBeginProcessing(message.eventId(), message.eventType(), message.payload(),
                    message.occurredAt())).thenReturn(true);
            doThrow(new IllegalStateException("read timeout"))
                    .when(settlementTransferService).processTransfer(42L, REQUEST_ID);

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(message)))
                    .isInstanceOf(AmqpRejectAndDontRequeueException.class);
            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
        }

        @Test
        @DisplayName("접수되면 DONE을 남기고 예외가 없다")
        void accepted_marksDone() throws IOException {
            OutboxCdcMessage message = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            when(inboxEventRepository.tryBeginProcessing(message.eventId(), message.eventType(), message.payload(),
                    message.occurredAt())).thenReturn(true);

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(message));

            verify(settlementTransferService).processTransfer(42L, REQUEST_ID);
            verify(inboxEventRepository).markDone(message.eventId());
        }
    }

    @Nested
    @DisplayName("DLQ 도착(recordFailedMessage)")
    class DeadLetter {

        private Message dlqMessage(OutboxEventType type, OutboxCdcMessage body) throws IOException {
            byte[] bytes = ("{\"eventId\":\"" + body.eventId() + "\"}").getBytes(StandardCharsets.UTF_8);
            MessageProperties properties = new MessageProperties();
            properties.setHeader("x-death", List.of(Map.of(
                    "queue", MqConstants.outboxQueueName(type), "reason", "rejected", "count", 1)));
            when(objectMapper.readValue(bytes, OutboxCdcMessage.class)).thenReturn(body);
            return new Message(bytes, properties);
        }

        @Test
        @DisplayName("지급요청이면 inbox를 FAILED로 확정하고, 그 사유로 정산을 FAILED(이니시스 확인요망)로 바꾼다")
        void settlementTransfer_marksInboxAndSettlementFailed() throws IOException {
            OutboxCdcMessage event = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, event);
            when(inboxEventRepository.markDeadLettered(eq(event.eventId()), startsWith("[지급요청 확인요망]")))
                    .thenReturn(Optional.of("[지급요청 확인요망] DLQ 도착(reason=rejected, retryCount=1) | 지급요청 거절"));

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

            verify(settlementTransferService).markNeedsInicisCheck(42L, REQUEST_ID,
                    "[지급요청 확인요망] DLQ 도착(reason=rejected, retryCount=1) | 지급요청 거절");
        }

        @Test
        @DisplayName("지급요청 inbox 행이 없어도(바뀐 행 없음) 정산은 DLQ 사유로 FAILED로 바꾼다")
        void settlementTransfer_noInboxRow_stillMarksSettlement() throws IOException {
            OutboxCdcMessage event = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, event);
            when(inboxEventRepository.markDeadLettered(eq(event.eventId()), anyString())).thenReturn(Optional.empty());

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

            verify(settlementTransferService).markNeedsInicisCheck(eq(42L), eq(REQUEST_ID), startsWith("[지급요청 확인요망] DLQ 도착("));
        }

        @Test
        @DisplayName("지급요청이면 inbox FAILED 확정과 정산 FAILED를 트랜잭션 하나 안에서 하고 한 번 커밋한다")
        void settlementTransfer_marksBothInOneTransaction() throws IOException {
            TransactionStatus tx = mock(TransactionStatus.class);
            when(transactionManager.getTransaction(any())).thenReturn(tx);
            OutboxCdcMessage event = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, event);
            when(inboxEventRepository.markDeadLettered(eq(event.eventId()), anyString())).thenReturn(Optional.of("사유"));

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

            InOrder order = inOrder(transactionManager, inboxEventRepository, settlementTransferService);
            order.verify(transactionManager).getTransaction(any());
            order.verify(inboxEventRepository).markDeadLettered(eq(event.eventId()), anyString());
            order.verify(settlementTransferService).markNeedsInicisCheck(42L, REQUEST_ID, "사유");
            order.verify(transactionManager).commit(tx);
            verify(transactionManager, times(1)).getTransaction(any());
            verify(transactionManager, never()).rollback(any());
        }

        @Test
        @DisplayName("정산 FAILED 처리가 실패하면 inbox FAILED 확정까지 같이 롤백하고 커밋하지 않는다")
        void settlementTransfer_settlementFails_rollsBackInboxToo() throws IOException {
            TransactionStatus tx = mock(TransactionStatus.class);
            when(transactionManager.getTransaction(any())).thenReturn(tx);
            OutboxCdcMessage event = settlementMessage(new SettlementTransferEvent(42L, REQUEST_ID));
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, event);
            when(inboxEventRepository.markDeadLettered(eq(event.eventId()), anyString())).thenReturn(Optional.empty());
            doThrow(new IllegalStateException("정산 갱신 실패"))
                    .when(settlementTransferService).markNeedsInicisCheck(eq(42L), eq(REQUEST_ID), anyString());

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message))
                    .hasMessageContaining("정산 갱신 실패");

            verify(transactionManager).rollback(tx);
            verify(transactionManager, never()).commit(any());
        }

        @Test
        @DisplayName("통합된 알림 큐(outbox.NOTIFICATION)에서 온 공지 알림도 outbox 경로로 inbox를 FAILED로 확정한다")
        void notificationQueue_marksInboxFailed() throws IOException {
            OutboxCdcMessage event = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION,
                    "{}", LocalDateTime.now());
            Message message = dlqMessage(OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION, event);

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

            verify(inboxEventRepository).markDeadLettered(eq(event.eventId()), startsWith("DLQ 도착("));
            verify(inboxEventRepository, never()).recordDirectFailure(any(), any(), any(), any());
            verify(settlementTransferService, never()).markNeedsInicisCheck(any(), any(), any());
        }

        @Test
        @DisplayName("다른 타입이면 inbox만 FAILED로 확정하고 정산은 건드리지 않는다")
        void otherType_marksInboxOnly() throws IOException {
            OutboxCdcMessage event = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.TICKET_NOTIFICATION, "{}",
                    LocalDateTime.now());
            Message message = dlqMessage(OutboxEventType.TICKET_NOTIFICATION, event);

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

            verify(inboxEventRepository).markDeadLettered(eq(event.eventId()), startsWith("DLQ 도착("));
            verify(settlementTransferService, never()).markNeedsInicisCheck(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("알림 옛 payload(수신자 단위 이전)")
    class LegacyAlarmPayload {

        @Test
        @DisplayName("수신자가 없는 옛 payload는 알림 기록 없이 처리권만 잡고, 발송을 건너뛴 채 DONE으로 끝낸다")
        void incompletePayload_skipsSendAndMarksDone() throws IOException {
            OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION,
                    "{\"noticeId\":1}", LocalDateTime.now());
            when(objectMapper.readValue(message.payload(), AlarmNotificationEvent.class))
                    .thenReturn(new AlarmNotificationEvent(null, null, null, null, null));
            when(inboxEventRepository.tryBeginProcessing(message.eventId(), message.eventType(), message.payload(),
                    message.occurredAt())).thenReturn(true);

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(message));

            verify(inboxEventRepository, never()).tryBeginAlarmProcessing(any(), any(), any(), any(), any());
            verify(fcmNotificationSender, never()).sendAlarm(any(), any());
            verify(inboxEventRepository).markDone(message.eventId());
        }

        @Test
        @DisplayName("FCM 발송이 실패하면 메일과 달리 FAILED를 남기고 예외를 던져 다시 보내게 한다")
        void sendFailure_rethrowsForRetry() throws IOException {
            AlarmNotificationEvent alarm = new AlarmNotificationEvent(1L, "s", "b",
                    com.yeogong.demo.alarm.AlarmSourceType.ORDER, 9L);
            OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.TICKET_NOTIFICATION,
                    "{\"raw\":1}", LocalDateTime.now());
            when(objectMapper.readValue(message.payload(), AlarmNotificationEvent.class)).thenReturn(alarm);
            when(inboxEventRepository.tryBeginAlarmProcessing(message.eventId(), message.eventType(), message.payload(),
                    message.occurredAt(), alarm)).thenReturn(true);
            when(inboxEventRepository.findIdByEventId(message.eventId())).thenReturn(Optional.of(500L));
            doThrow(new IllegalStateException("FCM 전송 실패")).when(fcmNotificationSender).sendAlarm(alarm, 500L);

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(message)))
                    .hasMessageContaining("FCM 전송 실패")
                    .isNotInstanceOf(AmqpRejectAndDontRequeueException.class);

            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(any());
        }
    }
}
