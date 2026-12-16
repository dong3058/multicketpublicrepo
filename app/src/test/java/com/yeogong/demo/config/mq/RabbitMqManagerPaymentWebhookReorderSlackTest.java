package com.yeogong.demo.config.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.event.event.PaymentWebhookReorderSlackEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.service.MemberOAuthUnlinkService;
import com.yeogong.demo.member.service.MemberWithdrawalCleanupService;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.service.PlatformPartnerClientService;
import com.yeogong.demo.performance.service.PerformanceAutoCompleteSyncService;
import com.yeogong.demo.performance.service.PerformanceDetailCacheService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.s3file.service.S3Service;
import com.yeogong.demo.settlement.service.SettlementTransferService;
import com.yeogong.demo.slack.SlackMsgDto;
import com.yeogong.demo.slack.SlackService;
import com.yeogong.demo.userlog.repository.UserLogJdbcRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RabbitMqManager}의 PAYMENT_WEBHOOK_REORDER_SLACK 소비 — 웹훅 순서 역전 의심 건을 관리자 Slack으로 보내는
 * 메시지 조립과 DONE/FAILED 표시만 본다. 협력 객체 호출만 확인하므로 mock으로 둔다(큐 배선은 다루지 않는다).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RabbitMqManager — 결제 웹훅 순서 역전 Slack 알림")
class RabbitMqManagerPaymentWebhookReorderSlackTest {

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

    private static final LocalDateTime DETECTED_AT = LocalDateTime.of(2026, 12, 13, 14, 30, 15);

    private OutboxCdcMessage beginProcessing(PaymentWebhookReorderSlackEvent event) throws IOException {
        OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
                "{\"raw\":\"" + UUID.randomUUID() + "\"}", LocalDateTime.now());
        when(inboxEventRepository.tryBeginProcessing(
                message.eventId(), message.eventType(), message.payload(), message.occurredAt()))
                .thenReturn(true);
        when(objectMapper.readValue(message.payload(), PaymentWebhookReorderSlackEvent.class)).thenReturn(event);
        return message;
    }

    private void processBatch(OutboxCdcMessage... messages) {
        ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(messages));
    }

    @Test
    @DisplayName("이벤트를 읽어 주문ID·주문 상태·도착한 웹훅 종류·감지 시각을 담은 Slack 메시지를 보내고 DONE을 남긴다")
    void sendsSlackMessageWithOrderStatusWebhookTypeAndDetectedAt() throws IOException {
        PaymentWebhookReorderSlackEvent event = new PaymentWebhookReorderSlackEvent(
                12345L, TicketOrderStatus.FAIL, "Transaction.Paid", null, DETECTED_AT);
        OutboxCdcMessage message = beginProcessing(event);

        processBatch(message);

        ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
        verify(slackService).createSlackMessage(captor.capture());
        SlackMsgDto msg = captor.getValue();
        assertThat(msg.getSubject()).contains("순서 역전");
        assertThat(msg.getContent())
                .contains("12345")
                .contains("FAIL")
                .contains("Transaction.Paid")
                .contains(DETECTED_AT.toString());
        assertThat(msg.getCreateAt()).isEqualTo(DETECTED_AT);
        verify(inboxEventRepository).markDone(message.eventId());
    }

    @Test
    @DisplayName("CANCEL로 확정된 주문이면 메시지의 주문 상태가 CANCEL로 나간다")
    void cancelStatus_isWrittenInContent() throws IOException {
        PaymentWebhookReorderSlackEvent event = new PaymentWebhookReorderSlackEvent(
                777L, TicketOrderStatus.CANCEL, "Transaction.Paid", null, DETECTED_AT);
        OutboxCdcMessage message = beginProcessing(event);

        processBatch(message);

        ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
        verify(slackService).createSlackMessage(captor.capture());
        assertThat(captor.getValue().getContent()).contains("777", "CANCEL", "Transaction.Paid");
    }

    @Test
    @DisplayName("이벤트마다 따로 처리한다 — 두 건이면 Slack을 두 번 보내고 각각 DONE을 남긴다")
    void multipleEvents_sentAndMarkedDoneEach() throws IOException {
        OutboxCdcMessage m1 = beginProcessing(new PaymentWebhookReorderSlackEvent(
                1L, TicketOrderStatus.FAIL, "Transaction.Paid", null, DETECTED_AT));
        OutboxCdcMessage m2 = beginProcessing(new PaymentWebhookReorderSlackEvent(
                2L, TicketOrderStatus.CANCEL, "Transaction.Paid", null, DETECTED_AT));

        processBatch(m1, m2);

        verify(slackService, org.mockito.Mockito.times(2)).createSlackMessage(any(SlackMsgDto.class));
        verify(inboxEventRepository).markDone(m1.eventId());
        verify(inboxEventRepository).markDone(m2.eventId());
    }

    @Test
    @DisplayName("Slack 발송이 실패하면 FAILED를 남기고 예외를 던져 재시도 대상이 된다(DONE 미표시)")
    void slackFailure_marksFailedAndRethrows() throws IOException {
        OutboxCdcMessage message = beginProcessing(new PaymentWebhookReorderSlackEvent(
                1L, TicketOrderStatus.FAIL, "Transaction.Paid", null, DETECTED_AT));
        doThrow(new RuntimeException("Slack 웹훅 실패")).when(slackService).createSlackMessage(any(SlackMsgDto.class));

        assertThatThrownBy(() -> processBatch(message)).hasMessageContaining("Slack 웹훅 실패");

        verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
        verify(inboxEventRepository, never()).markDone(message.eventId());
    }

    @Test
    @DisplayName("PG사 발생 시각이 있으면 Slack 본문에 'PG사 발생 시각: <값>' 줄로 싣는다")
    void pgTimestampPresent_isWrittenInContent() throws IOException {
        OutboxCdcMessage message = beginProcessing(new PaymentWebhookReorderSlackEvent(
                55L, TicketOrderStatus.FAIL, "Transaction.Paid", "2024-01-01T09:00", DETECTED_AT));

        processBatch(message);

        ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
        verify(slackService).createSlackMessage(captor.capture());
        assertThat(captor.getValue().getContent())
                .contains("PG사 발생 시각: 2024-01-01T09:00")
                .doesNotContain("(누락)");
        verify(inboxEventRepository).markDone(message.eventId());
    }

    /** 이벤트 하나를 처리해 보낸 Slack 메시지를 꺼낸다. */
    private SlackMsgDto sendAndCapture(PaymentWebhookReorderSlackEvent event) throws IOException {
        OutboxCdcMessage message = beginProcessing(event);
        processBatch(message);
        ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
        verify(slackService).createSlackMessage(captor.capture());
        verify(inboxEventRepository).markDone(message.eventId());
        return captor.getValue();
    }

    @Test
    @DisplayName("Paid + PENDING(금액 불일치) → '결제 금액 불일치 - PENDING 만료 처리에 위임됨' 제목과 위임 안내 문구")
    void paidPending_priceMismatchSubjectAndGuidance() throws IOException {
        SlackMsgDto msg = sendAndCapture(new PaymentWebhookReorderSlackEvent(
                101L, TicketOrderStatus.PENDING, "Transaction.Paid", "2024-01-01T09:00", DETECTED_AT));

        assertThat(msg.getSubject()).isEqualTo("[결제 웹훅] 결제 금액 불일치 - PENDING 만료 처리에 위임됨");
        assertThat(msg.getContent())
                .contains("주문 ID: 101", "주문 상태: PENDING", "도착한 웹훅: Transaction.Paid",
                        "PG사 발생 시각: 2024-01-01T09:00", "결제 금액이 주문 금액과 일치하지 않아",
                        "PENDING 만료 처리(딜레이큐/배치)가 PortOne 취소와 FAIL 확정을 진행합니다.")
                .doesNotContain("순서 역전", "결제 완료를 보고했습니다");
    }

    @Test
    @DisplayName("Failed(PENDING) → 'Transaction.Failed 수신 - PENDING 만료 처리에 위임됨' 제목과 상태 미변경 안내")
    void failed_delegationSubjectAndGuidance() throws IOException {
        SlackMsgDto msg = sendAndCapture(new PaymentWebhookReorderSlackEvent(
                102L, TicketOrderStatus.PENDING, "Transaction.Failed", null, DETECTED_AT));

        assertThat(msg.getSubject()).isEqualTo("[결제 웹훅] Transaction.Failed 수신 - PENDING 만료 처리에 위임됨");
        assertThat(msg.getContent())
                .contains("주문 ID: 102", "도착한 웹훅: Transaction.Failed", "PG사 발생 시각: (누락)",
                        "주문 상태는 바꾸지 않았으며")
                .doesNotContain("순서 역전", "결제 완료를 보고했습니다");
    }

    @Test
    @DisplayName("Cancelled + FAIL → '상태 불일치 의심 - 수동 확인 필요' 제목과 취소 완료 보고 안내")
    void cancelledFail_mismatchSubjectAndGuidance() throws IOException {
        SlackMsgDto msg = sendAndCapture(new PaymentWebhookReorderSlackEvent(
                103L, TicketOrderStatus.FAIL, "Transaction.Cancelled", "2024-01-01T09:00", DETECTED_AT));

        assertThat(msg.getSubject()).isEqualTo("[결제 웹훅] 상태 불일치 의심 - 수동 확인 필요");
        assertThat(msg.getContent())
                .contains("주문 ID: 103", "주문 상태: FAIL", "도착한 웹훅: Transaction.Cancelled",
                        "주문은 이미 FAIL로 확정됐으나 PortOne은 취소 완료를 보고했습니다.")
                .doesNotContain("결제 완료를 보고했습니다");
    }

    @Test
    @DisplayName("Paid + FAIL/CANCEL(기존 순서 역전) → 기존 '순서 역전 의심' 제목과 확정 상태를 넣은 결제 완료 보고 안내 유지")
    void paidFinalized_keepsReorderSubjectAndGuidance() throws IOException {
        SlackMsgDto msg = sendAndCapture(new PaymentWebhookReorderSlackEvent(
                104L, TicketOrderStatus.CANCEL, "Transaction.Paid", null, DETECTED_AT));

        assertThat(msg.getSubject()).isEqualTo("[결제 웹훅] 순서 역전 의심 - 수동 확인 필요");
        assertThat(msg.getContent())
                .contains("주문은 이미 CANCEL로 확정됐으나 PortOne은 결제 완료를 보고했습니다.");
    }

    @Test
    @DisplayName("PG사 발생 시각이 null이면 알림은 그대로 보내고 'PG사 발생 시각: (누락)'으로 표시한다")
    void pgTimestampNull_isMarkedMissing() throws IOException {
        OutboxCdcMessage message = beginProcessing(new PaymentWebhookReorderSlackEvent(
                56L, TicketOrderStatus.CANCEL, "Transaction.Paid", null, DETECTED_AT));

        processBatch(message);

        ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
        verify(slackService).createSlackMessage(captor.capture());
        assertThat(captor.getValue().getContent())
                .contains("PG사 발생 시각: (누락)")
                .doesNotContain("null");
        verify(inboxEventRepository).markDone(message.eventId());
    }
}
