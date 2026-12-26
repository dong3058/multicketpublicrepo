package com.yeogong.demo.config.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.alarm.AlarmSourceType;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.outbox.service.InboxEventService;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * outbox 소비의 중복 실행 방지를 실제 RabbitMQ·Postgres·Redis로 확인한다. 발행은 OutboxPollingScheduler와 같은 방식
 * (outboxEventExchange, 라우팅 키 = 큐 이름)으로 하고, 실제 리스너 컨테이너·재시도 인터셉터·inbox 처리권 쿼리·
 * 트랜잭션을 그대로 탄다.
 *
 * <p>외부 시스템인 FCM 발송({@link FcmNotificationSender})만 mock이다 — 몇 번 호출됐는지가 곧 "푸시가 몇 번
 * 나갔는가"다. 장애 주입이 필요한 경우만 {@link InboxEventRepository}를 spy로 감싸 특정 이벤트의 DONE 표시를
 * 실패시킨다(나머지 호출은 실제 쿼리).</p>
 *
 * <p>로컬에 Postgres(5432)·Redis(6379)·RabbitMQ(5672)가 떠 있어야 한다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
// 이 컨텍스트의 outbox 리스너가 살아 있으면 다른 컨텍스트의 메시지를 가로채므로 클래스가 끝나면 닫는다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("outbox 중복 전달·재시도 — 실제 RabbitMQ/Postgres 기반")
class OutboxDuplicateDeliveryIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    @MockBean private FcmNotificationSender fcmNotificationSender;
    @SpyBean private InboxEventRepository inboxEventRepository;

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private InboxEventService inboxEventService;

    // 전체 스위트 실행 중에는 86개 Spring 컨텍스트가 번갈아 뜨고 닫히며 리소스를 다퉈 컨슈머 처리가
    // 평소보다 느려질 수 있다 — 격리 실행 기준 여유(20초)보다 넉넉하게 둔다.
    private static final Duration TIMEOUT = Duration.ofSeconds(40);

    private final List<UUID> eventIds = new ArrayList<>();
    private final List<Long> refIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        reset(inboxEventRepository, fcmNotificationSender);
        refIds.forEach(refId -> jdbcTemplate.update("DELETE FROM user_log WHERE ref_id = ?", refId));
        eventIds.forEach(eventId -> jdbcTemplate.update("DELETE FROM inbox_event WHERE event_id = ?", eventId));
    }

    @Test
    @DisplayName("USER_LOG_BATCH 같은 메시지가 두 번 전달돼도 로그는 한 번만 적재되고 DONE이다")
    void userLogBatch_duplicateDelivery_insertsOnce() throws Exception {
        long refId = newRefId();
        OutboxCdcMessage message = userLogBatchMessage(refId, 3);

        publish(message);
        publish(message);

        awaitStatus(message.eventId(), "DONE");
        // 두 번째 전달까지 소비될 시간을 준 뒤 센다.
        Thread.sleep(2_000);
        assertThat(userLogCount(refId)).isEqualTo(3);
        assertThat(status(message.eventId())).isEqualTo("DONE");
    }

    @Test
    @DisplayName("USER_LOG_BATCH의 DONE 표시가 첫 시도에 실패하면 적재도 롤백되고, 그 자리 재시도에서 한 번만 적재된다")
    void userLogBatch_markDoneFailsOnce_noDuplicateRows() throws Exception {
        long refId = newRefId();
        OutboxCdcMessage message = userLogBatchMessage(refId, 3);
        AtomicInteger markDoneCalls = failMarkDone(message.eventId(), 1);

        publish(message);

        awaitStatus(message.eventId(), "DONE");
        assertThat(markDoneCalls.get()).isEqualTo(2);
        assertThat(userLogCount(refId)).isEqualTo(3);
    }

    @Test
    @DisplayName("USER_LOG_BATCH의 DONE 표시가 계속 실패하면 적재 0건·FAILED로 남고, 관리자 재실행이 한 번만 적재한다")
    void userLogBatch_markDoneAlwaysFails_thenAdminRetryInsertsOnce() throws Exception {
        long refId = newRefId();
        OutboxCdcMessage message = userLogBatchMessage(refId, 2);
        AtomicInteger markDoneCalls = failMarkDone(message.eventId(), Integer.MAX_VALUE);

        publish(message);

        awaitStatus(message.eventId(), "FAILED");
        // 재시도 2번이 다 끝날 때까지 기다린다(1초 백오프).
        awaitCondition(() -> markDoneCalls.get() >= 2);
        Thread.sleep(1_500);
        assertThat(status(message.eventId())).isEqualTo("FAILED");
        assertThat(userLogCount(refId)).isZero();

        reset(inboxEventRepository);
        Long inboxId = jdbcTemplate.queryForObject(
                "SELECT id FROM inbox_event WHERE event_id = ?", Long.class, message.eventId());
        inboxEventService.retry(inboxId);

        assertThat(status(message.eventId())).isEqualTo("DONE");
        assertThat(userLogCount(refId)).isEqualTo(2);

        // 끝난(DONE) 이벤트를 다시 재실행하면 거부된다 — 로그가 또 들어가지 않는다.
        assertThatThrownBy(() -> inboxEventService.retry(inboxId))
                .isInstanceOf(UnsupportedInboxEventRetryException.class);
        assertThat(userLogCount(refId)).isEqualTo(2);
    }

    @Test
    @DisplayName("TICKET_NOTIFICATION 같은 메시지가 처리 도중 다시 전달돼도 FCM은 한 번만 보낸다")
    void ticketNotification_duplicateDeliveryWhileProcessing_sendsOnce() throws Exception {
        AlarmNotificationEvent event = ticketEvent();
        Map<String, AtomicInteger> sends = countSends(Duration.ofMillis(800));
        OutboxCdcMessage message = message(OutboxEventType.TICKET_NOTIFICATION, objectMapper.writeValueAsString(event));

        // 첫 번째가 발송 중(처리권 유효)일 때 두 번째·세 번째가 도착하게 연달아 보낸다.
        publish(message);
        publish(message);
        publish(message);

        awaitStatus(message.eventId(), "DONE");
        // DONE 표시와 FCM 발송은 같은 트랜잭션이 아니라 markDone 커밋 후 비동기로 일어나므로, DONE이
        // 보여도 발송 호출이 아직 sends 맵에 반영 전일 수 있다 — 고정 sleep 대신 나타날 때까지 기다린다.
        awaitCondition(() -> sends.containsKey(event.subject()));
        assertThat(sends.get(event.subject()).get()).isEqualTo(1);
    }

    // 제목에 고유 값을 넣어 이벤트별 발송 시도를 구분한다.
    private AlarmNotificationEvent ticketEvent() {
        return new AlarmNotificationEvent(newRefId(), "pay-" + UUID.randomUUID(), "본문", AlarmSourceType.ORDER, 1L);
    }

    // 이벤트(제목)별 FCM 발송 시도 횟수를 센다. delay만큼 발송이 걸리는 것처럼 멈춘다.
    private Map<String, AtomicInteger> countSends(Duration delay) {
        Map<String, AtomicInteger> sends = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            AlarmNotificationEvent event = invocation.getArgument(0);
            sends.computeIfAbsent(event.subject(), k -> new AtomicInteger()).incrementAndGet();
            Thread.sleep(delay.toMillis());
            return 1;
        }).when(fcmNotificationSender).sendAlarm(any(AlarmNotificationEvent.class), any());
        return sends;
    }

    // ---- 도우미 ----

    private OutboxCdcMessage userLogBatchMessage(long refId, int count) throws Exception {
        UserLog[] logs = new UserLog[count];
        for (int i = 0; i < count; i++) {
            logs[i] = UserLog.builder()
                    .refType(RefType.PERFORMANCE).refId(refId)
                    .actAt(LocalDateTime.now()).actionType(ActionType.PERFORMANCE_VIEW)
                    .build();
        }
        return message(OutboxEventType.USER_LOG_BATCH, objectMapper.writeValueAsString(logs));
    }

    private OutboxCdcMessage message(OutboxEventType type, String payload) {
        UUID eventId = UUID.randomUUID();
        eventIds.add(eventId);
        return new OutboxCdcMessage(eventId, type, payload, LocalDateTime.now());
    }

    private void publish(OutboxCdcMessage message) {
        rabbitTemplate.convertAndSend(MqConstants.OUTBOX_EVENT_EXCHANGE,
                MqConstants.outboxQueueName(message.eventType()), message);
    }

    // 해당 이벤트의 markDone을 처음 failTimes번 실패시킨다. 다른 이벤트는 실제 쿼리를 탄다. 호출 횟수를 돌려준다.
    private AtomicInteger failMarkDone(UUID eventId, int failTimes) {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (eventId.equals(invocation.getArgument(0)) && calls.incrementAndGet() <= failTimes) {
                throw new IllegalStateException("주입한 DONE 표시 실패");
            }
            return invocation.callRealMethod();
        }).when(inboxEventRepository).markDone(any(UUID.class));
        return calls;
    }

    private long newRefId() {
        long refId = 8_000_000_000L + Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        refIds.add(refId);
        return refId;
    }

    private int userLogCount(long refId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM user_log WHERE ref_id = ?", Integer.class, refId);
    }

    private String status(UUID eventId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT status FROM inbox_event WHERE event_id = ?", String.class, eventId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void awaitStatus(UUID eventId, String expected) throws InterruptedException {
        awaitCondition(() -> expected.equals(status(eventId)));
    }

    private void awaitCondition(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("제한 시간 안에 조건을 만족하지 못함");
    }
}
