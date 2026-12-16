package com.yeogong.demo.config.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.payment.IniRequestId;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementMemo;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.repository.SettlementRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareBatchMessageListener;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * {@link RabbitMqManager}의 DLQ 처리 변경분을 실제 Postgres·RabbitMQ로 확인한다.
 * <ul>
 *   <li>지급요청(SETTLEMENT_TRANSFER) DLQ 도착 시 inbox FAILED 확정과 정산 FAILED가 실제로 한 트랜잭션에서 커밋·롤백되는지
 *       — 정산 쪽에 REQUIRES_NEW가 걸려 있으면 롤백 시 정산만 FAILED로 남는다.</li>
 *   <li>DLQ 리스너 컨테이너가 단건 리스너(배치 끔, 컨슈머 3, prefetch 10)로 떠 있는지, 알림 큐가 outbox.NOTIFICATION 하나인지.</li>
 * </ul>
 * DLQ 기록 메서드는 브로커를 거치지 않고 직접 부른다 — x-death 헤더를 클라이언트가 붙여 발행하는 건 브로커 버전에 따라
 * 달라 실제 dead-letter 경로를 재현하지 못한다.
 *
 * <p>로컬에 Postgres(5432)·Redis(6379)·RabbitMQ(5672)가 떠 있어야 한다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
// 이 컨텍스트의 outbox·DLQ 리스너가 살아 있으면 다른 컨텍스트의 메시지를 가로채므로 클래스가 끝나면 닫는다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("RabbitMqManager DLQ — 지급요청 트랜잭션 통합·단건 리스너 (실제 Postgres/RabbitMQ)")
class RabbitMqManagerDeadLetterIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    @MockBean private FcmNotificationSender fcmNotificationSender;
    @SpyBean private InboxEventRepository inboxEventRepository;

    @Autowired private RabbitMqManager rabbitMqManager;
    @Autowired private RabbitAdmin rabbitAdmin;
    @Autowired private org.springframework.amqp.rabbit.connection.ConnectionFactory connectionFactory;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private SettlementRepository settlementRepository;

    private static final LocalDate PAY_DATE = LocalDate.of(2026, 3, 2);

    private TransactionTemplate tx;
    private Long memberId;
    private Long performanceId;
    private Long settlementId;
    private String requestId;
    private UUID eventId;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        requestId = IniRequestId.generate();
        tx.executeWithoutResult(status -> {
            Member creator = Member.builder()
                    .email("dlq-" + UUID.randomUUID() + "@test.com")
                    .nickName("창작자")
                    .loginType(LoginType.LOCAL)
                    .memberType(MemberType.CREATOR)
                    .memberStatus(MemberStatus.COMPLETE)
                    .emailWhiteList(EmailWhiteList.NONE)
                    .build();
            entityManager.persist(creator);
            Performance performance = Performance.builder()
                    .kopisId("KOPIS-" + UUID.randomUUID())
                    .title("공연")
                    .venue_name("테스트 공연장")
                    .posterUrl("https://example.com/poster.jpg")
                    .area("서울특별시")
                    .member(creator)
                    .isOpenRun(false)
                    .build();
            performance.updateTicketAmount(100L);
            entityManager.persist(performance);
            Settlement settlement = new Settlement(performance, 1L, LocalDateTime.now(), creator, 9_350L,
                    PAY_DATE, new SettlementMemo(10_000L, 0L, new BigDecimal("6.5"), 9_350L));
            entityManager.persist(settlement);
            entityManager.flush();
            memberId = creator.getId();
            performanceId = performance.getId();
            settlementId = settlement.getId();
        });
        // 지급요청이 PROCESSING으로 나간 상태 — 이 X-Request-ID로 메시지가 처리되다 DLQ에 도착했다.
        tx.executeWithoutResult(status -> assertThat(settlementRepository.startTransfer(settlementId,
                SettlementStatus.PENDING, 0, 1, requestId, UUID.randomUUID(), PAY_DATE)).isEqualTo(1));

        // 소비자가 처리 도중 죽어 inbox가 RECEIVED로 남은 경우.
        eventId = UUID.randomUUID();
        inboxEventRepository.tryBeginProcessing(eventId, OutboxEventType.SETTLEMENT_TRANSFER, payload(), LocalDateTime.now());
        reset(inboxEventRepository);
    }

    @AfterEach
    void tearDown() {
        reset(inboxEventRepository);
        jdbcTemplate.update("DELETE FROM inbox_event WHERE event_id = ?", eventId);
        tx.executeWithoutResult(status -> {
            Settlement settlement = entityManager.find(Settlement.class, settlementId);
            if (settlement != null) entityManager.remove(settlement);
            Performance performance = entityManager.find(Performance.class, performanceId);
            if (performance != null) entityManager.remove(performance);
            Member member = entityManager.find(Member.class, memberId);
            if (member != null) entityManager.remove(member);
        });
    }

    @Test
    @DisplayName("지급요청 DLQ 도착 — inbox와 정산이 함께 커밋돼 둘 다 FAILED, 정산 사유에 확인요망 표시가 남는다")
    void settlementTransfer_commitsBoth() throws Exception {
        recordFailedMessage(dlqMessage());

        assertThat(inboxStatus()).isEqualTo("FAILED");
        Settlement settlement = reloadSettlement();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.FAILED);
        assertThat(settlement.getTransferId()).isEqualTo(requestId);
        assertThat(settlement.getLastTransferError()).startsWith("[지급요청 확인요망] DLQ 도착(");
    }

    @Test
    @DisplayName("지급요청 DLQ 도착 — 바깥 트랜잭션이 커밋 직전에 실패하면 정산도 inbox도 롤백된다(정산만 따로 커밋되지 않는다)")
    void settlementTransfer_outerRollback_rollsBackSettlementToo() throws Exception {
        // inbox 확정 시점(바깥 트랜잭션 안)에 커밋 직전 실패를 건다. 정산 변경이 별도 트랜잭션(REQUIRES_NEW)이면
        // 이미 커밋돼 FAILED로 남고, 같은 트랜잭션이면 PROCESSING으로 돌아간다.
        doAnswer(invocation -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("주입한 커밋 직전 실패");
                }
            });
            return invocation.callRealMethod();
        }).when(inboxEventRepository).markDeadLettered(any(UUID.class), anyString());

        Message message = dlqMessage();
        assertThatThrownBy(() -> recordFailedMessage(message)).hasMessageContaining("주입한 커밋 직전 실패");

        assertThat(inboxStatus()).isEqualTo("RECEIVED");
        assertThat(reloadSettlement().getStatus()).isEqualTo(SettlementStatus.PROCESSING);
    }

    @Test
    @DisplayName("DLQ 컨테이너는 단건 리스너(배치 끔)로 컨슈머 3개·prefetch 10으로 떠 있다")
    void dlqContainer_singleMessage() {
        SimpleMessageListenerContainer container = containers().get(MqConstants.DLQ_NAME);

        assertThat(container).isNotNull();
        assertThat(container.isRunning()).isTrue();
        assertThat(container.isConsumerBatchEnabled()).isFalse();
        assertThat(container.getMessageListener())
                .isInstanceOf(ChannelAwareMessageListener.class)
                .isNotInstanceOf(ChannelAwareBatchMessageListener.class);
        assertThat(ReflectionTestUtils.getField(container, "concurrentConsumers")).isEqualTo(3);
        assertThat(ReflectionTestUtils.getField(container, "maxConcurrentConsumers")).isEqualTo(3);
        assertThat(ReflectionTestUtils.getField(container, "prefetchCount")).isEqualTo(10);
    }

    @Test
    @DisplayName("알림 큐는 outbox.NOTIFICATION 하나로 선언·구독되고, 옛 알림 큐 두 개는 구독하지 않는다")
    void notificationQueue_unified() {
        Map<String, SimpleMessageListenerContainer> containers = containers();

        SimpleMessageListenerContainer notification = containers.get("outbox.NOTIFICATION");
        assertThat(notification).isNotNull();
        assertThat(notification.isConsumerBatchEnabled()).isFalse();
        assertThat(ReflectionTestUtils.getField(notification, "prefetchCount")).isEqualTo(10);
        assertThat(rabbitAdmin.getQueueProperties("outbox.NOTIFICATION")).isNotNull();
        assertThat(containers).doesNotContainKeys(
                "outbox.TICKET_NOTIFICATION", "outbox.PERFORMANCE_NOTICE_NOTIFICATION");
    }

    @Test
    @DisplayName("지급요청 DLQ 도착 — 헤더(biz-id, event-type)가 있고 본문이 깨졌으면 inbox만 FAILED(정산 수동 확인 필요)로 커밋되고 정산은 PROCESSING 그대로다")
    void settlementTransfer_headersWithBrokenBody_marksInboxOnly() {
        MessageProperties properties = new MessageProperties();
        properties.setHeader("x-death", List.of(Map.of(
                "queue", MqConstants.outboxQueueName(OutboxEventType.SETTLEMENT_TRANSFER),
                "reason", "rejected", "count", 1)));
        properties.setHeader(MqConstants.BIZ_ID_HEADER, eventId.toString());
        properties.setHeader(MqConstants.EVENT_TYPE_HEADER, OutboxEventType.SETTLEMENT_TRANSFER.name());
        Message message = new Message("{깨진 본문".getBytes(java.nio.charset.StandardCharsets.UTF_8), properties);

        recordFailedMessage(message);

        assertThat(inboxStatus()).isEqualTo("FAILED");
        String failureReason = jdbcTemplate.queryForObject(
                "SELECT failure_reason FROM inbox_event WHERE event_id = ?", String.class, eventId);
        assertThat(failureReason).contains("[지급요청 확인요망] DLQ 도착(").contains("본문 해석 실패");
        assertThat(reloadSettlement().getStatus()).isEqualTo(SettlementStatus.PROCESSING);
    }

    @Test
    @DisplayName("outbox 큐 선언 — 실제 브로커에 quorum 큐로 만들어진다(같은 이름을 classic으로 다시 선언하면 브로커가 거부한다)")
    void outboxQueue_declaredAsQuorumOnBroker() {
        String queueName = "test.mqDeliveryLimit.quorum." + UUID.randomUUID();
        try {
            invokeOnTarget("createOutboxQueue", queueName);

            assertThat(rabbitAdmin.getQueueProperties(queueName)).isNotNull();
            assertThat(declareSucceeds(queueName, Map.of("x-queue-type", "classic"))).isFalse();
            assertThat(declareSucceeds(queueName, Map.of(
                    "x-queue-type", "quorum",
                    "x-delivery-limit", MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT,
                    "x-dead-letter-exchange", MqConstants.DLX_NAME,
                    "x-dead-letter-routing-key", MqConstants.DLQ_NAME))).isTrue();
        } finally {
            rabbitAdmin.deleteQueue(queueName);
        }
    }

    @Test
    @DisplayName("outbox 큐 선언 — 같은 이름의 classic 큐가 이미 있으면 예외 없이 넘어가고 기존 classic 큐가 그대로 남는다")
    void outboxQueue_existingClassicQueue_keepsClassic() {
        String queueName = "test.mqDeliveryLimit.classic." + UUID.randomUUID();
        try {
            assertThat(declareSucceeds(queueName, Map.of("x-queue-type", "classic"))).isTrue();

            assertThatCode(() -> invokeOnTarget("createOutboxQueue", queueName)).doesNotThrowAnyException();

            assertThat(rabbitAdmin.getQueueProperties(queueName)).isNotNull();
            assertThat(declareSucceeds(queueName, Map.of("x-queue-type", "classic"))).isTrue();
        } finally {
            rabbitAdmin.deleteQueue(queueName);
        }
    }

    // ---- 도우미 ----

    private Object invokeOnTarget(String method, Object... args) {
        Object target = AopTestUtils.getUltimateTargetObject(rabbitMqManager);
        return ReflectionTestUtils.invokeMethod(target, method, args);
    }

    // RabbitAdmin을 거치지 않고 클라이언트 채널로 직접 선언한다 — 브로커가 인자 불일치(PRECONDITION_FAILED)로 거부하면
    // 채널이 닫히며 IOException이 난다. RabbitAdmin 설정(선언 예외 무시 여부)에 영향받지 않고 큐 종류를 확인하려는 것이다.
    private boolean declareSucceeds(String queueName, Map<String, Object> args) {
        try (org.springframework.amqp.rabbit.connection.Connection connection = connectionFactory.createConnection()) {
            com.rabbitmq.client.Channel channel = connection.createChannel(false);
            try {
                channel.queueDeclare(queueName, true, false, false, args);
                return true;
            } catch (java.io.IOException e) {
                return false;
            } finally {
                try {
                    if (channel.isOpen()) {
                        channel.close();
                    }
                } catch (Exception ignored) {
                    // 거부로 이미 닫힌 채널 — 정리만 한다.
                }
            }
        }
    }

    private String payload() {
        try {
            return objectMapper.writeValueAsString(new SettlementTransferEvent(settlementId, requestId));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Message dlqMessage() throws Exception {
        OutboxCdcMessage body = new OutboxCdcMessage(eventId, OutboxEventType.SETTLEMENT_TRANSFER, payload(),
                LocalDateTime.now());
        MessageProperties properties = new MessageProperties();
        properties.setHeader("x-death", List.of(Map.of(
                "queue", MqConstants.outboxQueueName(OutboxEventType.SETTLEMENT_TRANSFER),
                "reason", "rejected", "count", 1)));
        return new Message(objectMapper.writeValueAsBytes(body), properties);
    }

    private void recordFailedMessage(Message message) {
        Object target = AopTestUtils.getUltimateTargetObject(rabbitMqManager);
        ReflectionTestUtils.invokeMethod(target, "recordFailedMessage", message);
    }

    @SuppressWarnings("unchecked")
    private Map<String, SimpleMessageListenerContainer> containers() {
        Object target = AopTestUtils.getUltimateTargetObject(rabbitMqManager);
        return (Map<String, SimpleMessageListenerContainer>) ReflectionTestUtils.getField(target, "map");
    }

    private String inboxStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM inbox_event WHERE event_id = ?", String.class, eventId);
    }

    private Settlement reloadSettlement() {
        return tx.execute(status -> {
            entityManager.clear();
            return entityManager.find(Settlement.class, settlementId);
        });
    }
}
