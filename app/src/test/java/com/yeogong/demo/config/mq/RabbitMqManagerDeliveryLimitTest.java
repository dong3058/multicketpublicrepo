package com.yeogong.demo.config.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.service.MemberOAuthUnlinkService;
import com.yeogong.demo.member.service.MemberWithdrawalCleanupService;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import com.yeogong.demo.payment.service.PlatformPartnerClientService;
import com.yeogong.demo.performance.service.PerformanceAutoCompleteSyncService;
import com.yeogong.demo.performance.service.PerformanceDetailCacheService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.s3file.service.S3Service;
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
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RabbitMqManager}의 이번 변경분(feat/mqDeliveryLimit)을 협력 객체 호출 기준으로 확인한다.
 * <ul>
 *   <li>DLQ 도착 메시지의 이벤트 id·타입을 헤더(biz-id, event-type)에서 먼저 읽어, 본문이 깨져도 inbox를 FAILED로 확정한다.
 *       헤더가 없거나 값이 잘못됐으면 본문으로 대신 해석한다.</li>
 *   <li>지급요청은 DLQ 메시지 본문 해석이 실패해도 같은 이벤트 id로 outbox_event를 조회해 원본 payload를
 *       복구한다. 복구에도 실패하면(outbox_event row 없음) inbox만 FAILED로 남긴다.</li>
 *   <li>outbox 큐를 quorum(전달 한도 x-delivery-limit, DLX 연결)으로 선언하고, 선언이 거부되면 기동을 막지 않는다.
 *       옛 단일 큐는 classic 그대로다.</li>
 * </ul>
 * 큐 선언은 RabbitAdmin에 넘기는 인자만 보는 배선 확인이라 mock으로 둔다. 실제 브로커가 quorum 선언을 받는지·classic 큐와
 * 충돌할 때 기동이 이어지는지는 {@code RabbitMqManagerDeadLetterIntegrationTest}에서 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RabbitMqManager — DLQ 헤더 우선 해석·outbox quorum 큐 선언")
class RabbitMqManagerDeliveryLimitTest {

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
    @Mock private OutboxEventRepository outboxEventRepository;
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
    private static final byte[] BROKEN_BODY = "{깨진 본문".getBytes(StandardCharsets.UTF_8);

    @Nested
    @DisplayName("DLQ 도착 — 헤더(biz-id, event-type) 우선 해석")
    class DeadLetterHeader {

        @Test
        @DisplayName("헤더가 있으면 본문을 해석하지 않고 헤더의 이벤트 id로 inbox를 FAILED로 확정한다 — 본문이 깨져 있어도 된다")
        void headers_markInboxFailedWithoutReadingBody() throws IOException {
            UUID eventId = UUID.randomUUID();
            Message message = dlqMessage(OutboxEventType.TICKET_NOTIFICATION, BROKEN_BODY,
                    eventId.toString(), OutboxEventType.TICKET_NOTIFICATION.name());

            recordFailedMessage(message);

            verify(inboxEventRepository).markDeadLettered(eventId, "DLQ 도착(reason=rejected, retryCount=1)");
            verify(objectMapper, never()).readValue(any(byte[].class), eq(OutboxCdcMessage.class));
            verify(inboxEventRepository, never()).recordDirectFailure(any(), any(), any(), any());
            verify(settlementTransferService, never()).markNeedsInicisCheck(any(), any(), any());
        }

        @Test
        @DisplayName("헤더가 없으면(헤더를 싣기 전 발행분) 예전처럼 본문의 이벤트 id로 inbox를 FAILED로 확정한다")
        void noHeaders_fallsBackToBody() throws IOException {
            OutboxCdcMessage body = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.TICKET_NOTIFICATION, "{}",
                    LocalDateTime.now());
            byte[] bytes = "{\"body\":1}".getBytes(StandardCharsets.UTF_8);
            Message message = dlqMessage(OutboxEventType.TICKET_NOTIFICATION, bytes, null, null);
            when(objectMapper.readValue(bytes, OutboxCdcMessage.class)).thenReturn(body);

            recordFailedMessage(message);

            verify(inboxEventRepository).markDeadLettered(eq(body.eventId()), startsWith("DLQ 도착("));
        }

        @Test
        @DisplayName("biz-id 헤더가 UUID 형식이 아니면 본문의 이벤트 id로 대신 확정한다")
        void malformedBizId_fallsBackToBody() throws IOException {
            OutboxCdcMessage body = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.TICKET_NOTIFICATION, "{}",
                    LocalDateTime.now());
            byte[] bytes = "{\"body\":2}".getBytes(StandardCharsets.UTF_8);
            Message message = dlqMessage(OutboxEventType.TICKET_NOTIFICATION, bytes,
                    "uuid-아님", OutboxEventType.TICKET_NOTIFICATION.name());
            when(objectMapper.readValue(bytes, OutboxCdcMessage.class)).thenReturn(body);

            recordFailedMessage(message);

            verify(inboxEventRepository).markDeadLettered(eq(body.eventId()), startsWith("DLQ 도착("));
        }

        @Test
        @DisplayName("event-type 헤더가 알 수 없는 값이면 본문으로 대신 해석한다")
        void unknownEventType_fallsBackToBody() throws IOException {
            OutboxCdcMessage body = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.TICKET_NOTIFICATION, "{}",
                    LocalDateTime.now());
            byte[] bytes = "{\"body\":3}".getBytes(StandardCharsets.UTF_8);
            Message message = dlqMessage(OutboxEventType.TICKET_NOTIFICATION, bytes,
                    body.eventId().toString(), "NO_SUCH_TYPE");
            when(objectMapper.readValue(bytes, OutboxCdcMessage.class)).thenReturn(body);

            recordFailedMessage(message);

            verify(inboxEventRepository).markDeadLettered(eq(body.eventId()), startsWith("DLQ 도착("));
        }

        @Test
        @DisplayName("헤더도 없고 본문도 해석할 수 없으면 아무것도 기록하지 않고 예외 없이 끝낸다")
        void noHeaders_brokenBody_recordsNothing() throws IOException {
            Message message = dlqMessage(OutboxEventType.TICKET_NOTIFICATION, BROKEN_BODY, null, null);
            when(objectMapper.readValue(BROKEN_BODY, OutboxCdcMessage.class)).thenThrow(new IOException("깨진 본문"));

            assertThatCode(() -> recordFailedMessage(message)).doesNotThrowAnyException();

            verify(inboxEventRepository, never()).markDeadLettered(any(), anyString());
            verify(inboxEventRepository, never()).recordDirectFailure(any(), any(), any(), any());
        }

        @Test
        @DisplayName("지급요청 헤더가 있고 본문을 해석하면, 헤더의 이벤트 id로 inbox를 확정하고 정산을 FAILED(이니시스 확인요망)로 바꾼다")
        void settlementTransferHeaders_validBody_marksInboxAndSettlement() throws IOException {
            UUID eventId = UUID.randomUUID();
            OutboxCdcMessage body = new OutboxCdcMessage(eventId, OutboxEventType.SETTLEMENT_TRANSFER,
                    "{\"raw\":\"" + UUID.randomUUID() + "\"}", LocalDateTime.now());
            byte[] bytes = "{\"body\":4}".getBytes(StandardCharsets.UTF_8);
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, bytes,
                    eventId.toString(), OutboxEventType.SETTLEMENT_TRANSFER.name());
            when(objectMapper.readValue(bytes, OutboxCdcMessage.class)).thenReturn(body);
            when(objectMapper.readValue(body.payload(), SettlementTransferEvent.class))
                    .thenReturn(new SettlementTransferEvent(42L, REQUEST_ID));
            when(inboxEventRepository.markDeadLettered(eq(eventId), startsWith("[지급요청 확인요망] DLQ 도착(")))
                    .thenReturn(Optional.of("사유"));

            recordFailedMessage(message);

            verify(settlementTransferService).markNeedsInicisCheck(42L, REQUEST_ID, "사유");
        }

        @Test
        @DisplayName("지급요청 헤더가 있고 본문 해석이 실패해도, 같은 이벤트 id로 outbox_event의 원본 payload를 복구하면 " +
                "정산을 FAILED(이니시스 확인요망)로 바꾼다")
        void settlementTransferHeaders_brokenBody_recoversFromOutboxEvent() throws IOException {
            UUID eventId = UUID.randomUUID();
            String recoveredPayload = "{\"raw\":\"" + UUID.randomUUID() + "\"}";
            OutboxEvent outboxEvent = OutboxEvent.builder()
                    .eventId(eventId)
                    .eventType(OutboxEventType.SETTLEMENT_TRANSFER)
                    .payload(recoveredPayload)
                    .build();
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, BROKEN_BODY,
                    eventId.toString(), OutboxEventType.SETTLEMENT_TRANSFER.name());
            when(objectMapper.readValue(BROKEN_BODY, OutboxCdcMessage.class)).thenThrow(new IOException("깨진 본문"));
            when(outboxEventRepository.findByEventId(eventId)).thenReturn(Optional.of(outboxEvent));
            when(objectMapper.readValue(recoveredPayload, SettlementTransferEvent.class))
                    .thenReturn(new SettlementTransferEvent(42L, REQUEST_ID));
            when(inboxEventRepository.markDeadLettered(eq(eventId), startsWith("[지급요청 확인요망] DLQ 도착(")))
                    .thenReturn(Optional.of("사유"));

            recordFailedMessage(message);

            verify(settlementTransferService).markNeedsInicisCheck(42L, REQUEST_ID, "사유");
            verify(inboxEventRepository, never()).markDeadLettered(eq(eventId), contains("본문 해석 실패"));
        }

        @Test
        @DisplayName("지급요청 헤더가 있고 본문 해석도, outbox_event 복구(같은 이벤트 id의 row 없음)도 실패하면 " +
                "inbox만 FAILED(정산 수동 확인 필요)로 확정하고 정산은 건드리지 않는다")
        void settlementTransferHeaders_brokenBodyAndNoOutboxEvent_marksInboxOnly() throws IOException {
            UUID eventId = UUID.randomUUID();
            Message message = dlqMessage(OutboxEventType.SETTLEMENT_TRANSFER, BROKEN_BODY,
                    eventId.toString(), OutboxEventType.SETTLEMENT_TRANSFER.name());
            when(objectMapper.readValue(BROKEN_BODY, OutboxCdcMessage.class)).thenThrow(new IOException("깨진 본문"));
            when(outboxEventRepository.findByEventId(eventId)).thenReturn(Optional.empty());

            recordFailedMessage(message);

            verify(inboxEventRepository).markDeadLettered(eq(eventId), startsWith("[지급요청 확인요망] DLQ 도착("));
            verify(inboxEventRepository).markDeadLettered(eq(eventId), contains("본문 해석 실패"));
            verifyNoInteractions(settlementTransferService);
            verify(transactionManager, never()).getTransaction(any());
        }

        private Message dlqMessage(OutboxEventType originType, byte[] body, String bizId, String eventType) {
            MessageProperties properties = new MessageProperties();
            properties.setHeader("x-death", List.of(Map.of(
                    "queue", MqConstants.outboxQueueName(originType), "reason", "rejected", "count", 1)));
            if (bizId != null) {
                properties.setHeader(MqConstants.BIZ_ID_HEADER, bizId);
            }
            if (eventType != null) {
                properties.setHeader(MqConstants.EVENT_TYPE_HEADER, eventType);
            }
            return new Message(body, properties);
        }

        private void recordFailedMessage(Message message) {
            ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);
        }
    }

    @Nested
    @DisplayName("outbox 큐 선언 — quorum + 전달 한도")
    class OutboxQueueDeclaration {

        @Test
        @DisplayName("outbox 큐는 durable quorum 큐로, 전달 한도 2와 DLX·DLQ 라우팅 키를 걸어 선언한다")
        void outboxQueue_declaredAsQuorumWithDeliveryLimit() {
            Queue queue = ReflectionTestUtils.invokeMethod(rabbitMqManager, "createOutboxQueue", "outbox.TEST");

            assertThat(queue).isNotNull();
            assertThat(queue.getName()).isEqualTo("outbox.TEST");
            assertThat(queue.isDurable()).isTrue();
            assertThat(queue.isExclusive()).isFalse();
            assertThat(queue.isAutoDelete()).isFalse();
            assertThat(queue.getArguments())
                    .containsEntry("x-queue-type", "quorum")
                    .containsEntry("x-delivery-limit", 2)
                    .containsEntry("x-dead-letter-exchange", MqConstants.DLX_NAME)
                    .containsEntry("x-dead-letter-routing-key", MqConstants.DLQ_NAME);
            assertThat(MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT).isEqualTo(2);
            verify(rabbitAdmin).declareQueue(queue);
        }

        @Test
        @DisplayName("브로커가 quorum 선언을 거부해도(같은 이름의 classic 큐가 있음) 예외를 던지지 않고 큐를 돌려줘 바인딩·소비를 이어 간다")
        void outboxQueue_declarationRejected_doesNotThrow() {
            doThrow(new AmqpIOException(new IOException("PRECONDITION_FAILED - inequivalent arg 'x-queue-type'")))
                    .when(rabbitAdmin).declareQueue(any(Queue.class));

            Queue[] holder = new Queue[1];
            assertThatCode(() -> holder[0] = ReflectionTestUtils.invokeMethod(rabbitMqManager, "createOutboxQueue", "outbox.TEST"))
                    .doesNotThrowAnyException();

            assertThat(holder[0]).isNotNull();
            assertThat(holder[0].getName()).isEqualTo("outbox.TEST");
        }

        @Test
        @DisplayName("옛 단일 큐(outboxEventQueue)는 quorum으로 바꾸지 않고 classic(x-queue-type·전달 한도 없음)에 DLX만 걸어 선언한다")
        void legacyQueue_staysClassic() {
            Queue queue = ReflectionTestUtils.invokeMethod(rabbitMqManager, "createLegacyOutboxQueue",
                    MqConstants.LEGACY_OUTBOX_EVENT_QUEUE);

            assertThat(queue).isNotNull();
            assertThat(queue.getName()).isEqualTo(MqConstants.LEGACY_OUTBOX_EVENT_QUEUE);
            assertThat(queue.isDurable()).isTrue();
            assertThat(queue.getArguments())
                    .doesNotContainKeys("x-queue-type", "x-delivery-limit")
                    .containsEntry("x-dead-letter-exchange", MqConstants.DLX_NAME)
                    .containsEntry("x-dead-letter-routing-key", MqConstants.DLQ_NAME);
            verify(rabbitAdmin).declareQueue(queue);
        }
    }
}
