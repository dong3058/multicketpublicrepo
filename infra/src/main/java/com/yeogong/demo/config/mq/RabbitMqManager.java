package com.yeogong.demo.config.mq;

import com.yeogong.demo.outbox.port.OutboxEventRetrier;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.repository.UserLogJdbcRepository;
import com.yeogong.demo.slack.SlackMsgDto;
import com.yeogong.demo.slack.SlackService;
import com.yeogong.demo.event.event.BusinessAuthPartnerContactSyncEvent;
import com.yeogong.demo.event.event.ConsentDocumentCacheEvictEvent;
import com.yeogong.demo.event.event.CreatorWhitelistBypassSlackEvent;
import com.yeogong.demo.event.event.PaymentWebhookReorderSlackEvent;
import com.yeogong.demo.event.event.InquiryCreatedSlackEvent;
import com.yeogong.demo.event.event.MaintenanceRedisEvictEvent;
import com.yeogong.demo.event.event.PerformanceAutoCompleteSyncEvent;
import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.settlement.service.SettlementTransferService;
import com.yeogong.demo.event.event.MemberRejectedMailEvent;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import com.yeogong.demo.event.event.PerformanceDetailCacheEvictEvent;
import com.yeogong.demo.performance.festival.service.FestivalCardCacheService;
import com.yeogong.demo.event.event.PlatformPartnerRegistrationEvent;
import com.yeogong.demo.event.event.UserDelEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.event.event.TicketMailEvent;
import com.yeogong.demo.mail.domain.MemberRejectMailData;
import com.yeogong.demo.mail.domain.TicketMailData;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.event.MemberMqEvent;
import com.yeogong.demo.member.service.MemberOAuthUnlinkService;
import com.yeogong.demo.member.service.MemberWithdrawalCleanupService;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import com.yeogong.demo.payment.service.PlatformPartnerClientService;
import com.yeogong.demo.performance.service.PerformanceAutoCompleteSyncService;
import com.yeogong.demo.performance.service.PerformanceDetailCacheService;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.redis.service.ConsentDocumentRedisService;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import com.yeogong.demo.s3file.service.S3Service;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareBatchMessageListener;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.EnumSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * outbox 이벤트 MQ 소비 창구. 지금은 OutboxEventType마다 전용 큐(outbox.<타입명>)를 두고 같은 처리 로직으로
 * 소비한다({@link #outboxEventSetting}). 아래는 그 전 단계(단일 outboxEventQueue로 모은 경위)의 설명이다.
 * 예전에는 이 클래스가 memberEventQueue/
 * ticketNotificationQueue/logQueue/r2UploadQueue/settlementTransferQueue까지 총 6개 큐를
 * 각자의 배치 컨슈머로 따로 소비했는데, 그 5개는 전부 "outbox_event에서 CDC로 발행된 이벤트를
 * forward만 하는" 큐였다(직접 발행하는 프로듀서가 하나도 남지 않음 — docs/OUTBOX_CDC_FLOW_DEV.md
 * 참고). forward 홉 자체가 더 이상 새로운 보장을 추가하지 않으므로(outboxEventQueue 시점에 이미
 * 커밋된 이벤트) 그 5개 큐를 없애고, 그 컨슈머 로직을 {@link #processByType}로 그대로 옮겨
 * outboxEventQueue 소비 안에서 직접 처리한다. 배치 소비(USER_LOG bulk insert, R2_OBJECT_UPLOAD
 * bulk update)가 필요한 타입은 {@link #processOutboxBatch}가
 * 한 번의 수신 배치를 이벤트 타입별로 묶어({@code byType}) 그 묶음 그대로 넘겨줘서 동일한 배치
 * 이점을 유지한다.
 */
@Configuration
@Slf4j
@RequiredArgsConstructor
public class RabbitMqManager implements OutboxEventRetrier {

    private final CachingConnectionFactory connectionFactory;
    private final RabbitAdmin rabbitAdmin;
    private final ObjectMapper objectMapper;
    private final RetryOperationsInterceptor batchRetryOperationsInterceptor;
    private final FcmNotificationSender fcmNotificationSender;
    private final RedisUserInfoService redisUserInfoService;
    private final PerformanceUpdateService performanceUpdateService;
    private final MemberOAuthUnlinkService memberOAuthUnlinkService;
    private final MemberWithdrawalCleanupService memberWithdrawalCleanupService;
    private final PlatformPartnerClientService platformPartnerClientService;
    private final S3Service s3Service;
    private final UserLogJdbcRepository userLogJdbcRepository;
    private final MailService mailService;
    private final InboxEventRepository inboxEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final BusinessAuthService businessAuthService;
    private final SlackService slackService;
    private final PerformanceDetailCacheService performanceDetailCacheService;
    private final FestivalCardCacheService festivalCardCacheService;
    private final MaintenanceCacheService maintenanceCacheService;
    private final ConsentDocumentRedisService consentDocumentRedisService;
    private final NoticeRedisService noticeRedisService;
    private final PerformanceAutoCompleteSyncService performanceAutoCompleteSyncService;
    private final SettlementTransferService settlementTransferService;
    private final PlatformTransactionManager transactionManager;
    private final ConcurrentHashMap<String, SimpleMessageListenerContainer> map = new ConcurrentHashMap<>();

    // outbox 큐는 평소 컨슈머 1개로 돌고, 큐가 밀리면 컨테이너가 이 수까지 늘린다. 큐가 10개가 넘어
    // 전부 고정 3개씩 띄우면 유휴 스레드·채널만 30개를 넘는다.
    private static final int OUTBOX_QUEUE_CONSUMERS = 1;
    private static final int OUTBOX_QUEUE_MAX_CONSUMERS = 3;
    private static final int DEFAULT_BATCH_SIZE = 15;
    private static final int DEFAULT_PREFETCH = 30;
    // 1건씩 처리하는 큐(이니시스, 회원, 알림, DLQ)의 prefetch — 한 컨슈머가 미리 받아 두는 미확인 메시지 수.
    private static final int SINGLE_MESSAGE_PREFETCH = 10;
    // 옛 단일 큐는 배포 전에 쌓인 메시지만 비우면 되므로 1개로 충분하다.
    private static final int LEGACY_OUTBOX_CONSUMERS = 1;
    private static final int DLQ_CONSUMERS = 3;

    @PostConstruct
    public void setting() {
        createBasicSetting();
        outboxEventSetting();
    }

    // outbox 이벤트를 처리 성격별 큐(OutboxQueue)로 받는다. 큐마다 컨테이너가 따로라 한 큐의 적체·재시도 대기가
    // 다른 큐 처리를 막지 않는다. 한 건씩 처리하는 큐(이니시스, 회원, 알림)는 배치 모드를 끈 단건 리스너로 받는다. 옛 단일 큐(outboxEventQueue)도 남은
    // 메시지를 마저 비우도록 같은 리스너로 계속 소비한다. 처리 전 inboxEventRepository.tryBeginProcessing이
    // 이벤트 id 기준으로 처리권(lease)을 잡아, 완료됐거나 다른 소비자가 처리 중인 이벤트는 건너뛴다.
    public void outboxEventSetting() {
        DirectExchange exchange = createOutboxEventExchange();
        ChannelAwareBatchMessageListener batchListener = outboxMessageListener();
        ChannelAwareMessageListener singleListener = outboxSingleMessageListener();

        for (OutboxQueue outboxQueue : OutboxQueue.values()) {
            String queueName = outboxQueue.queueName();
            rabbitAdmin.declareBinding(BindingBuilder.bind(createOutboxQueue(queueName)).to(exchange).with(queueName));
            if (outboxQueue.isSingleMessage()) {
                startSingleMessageContainer(queueName, singleListener, OUTBOX_QUEUE_CONSUMERS, OUTBOX_QUEUE_MAX_CONSUMERS,
                        SINGLE_MESSAGE_PREFETCH);
            } else {
                startContainer(queueName, batchListener, OUTBOX_QUEUE_CONSUMERS, OUTBOX_QUEUE_MAX_CONSUMERS,
                        DEFAULT_BATCH_SIZE, DEFAULT_PREFETCH);
            }
        }

        String legacyQueue = MqConstants.LEGACY_OUTBOX_EVENT_QUEUE;
        rabbitAdmin.declareBinding(BindingBuilder.bind(createLegacyOutboxQueue(legacyQueue)).to(exchange).with(legacyQueue));
        startContainer(legacyQueue, batchListener, LEGACY_OUTBOX_CONSUMERS, LEGACY_OUTBOX_CONSUMERS,
                DEFAULT_BATCH_SIZE, DEFAULT_PREFETCH);
    }

    // 1건씩 처리하는 큐용 — 배치 모드를 끄고 메시지 하나마다 리스너가 불린다. 재시도(batchRetryOperationsInterceptor)도
    // 이 한 건만 다시 시도한다.
    private ChannelAwareMessageListener outboxSingleMessageListener() {
        return (message, channel) -> {
            OutboxCdcMessage event;
            try {
                event = objectMapper.readValue(message.getBody(), OutboxCdcMessage.class);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            processOutboxBatch(List.of(event));
        };
    }

    private ChannelAwareBatchMessageListener outboxMessageListener() {
        return (messages, channel) -> {
            try {
                List<OutboxCdcMessage> events = new ArrayList<>();
                messages.forEach(x -> {
                    try {
                        events.add(objectMapper.readValue(x.getBody(), OutboxCdcMessage.class));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
                processOutboxBatch(events);
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage());
            }
        };
    }

    // 수신 배치를 이벤트 타입별로 묶어(순서 보존을 위해 LinkedHashMap) 타입마다 한 번씩
    // processByType을 호출한다 — USER_LOG/R2_OBJECT_UPLOAD처럼 묶음으로 처리하는
    // 타입이 배치 이점을 유지하게 하기 위해서다. 타입별 큐에서 온 배치는 묶음이 하나뿐이고, 여러 타입이
    // 섞이는 건 옛 단일 큐(outboxEventQueue)에 남은 메시지뿐이다.
    // 처리권을 잡은 이벤트는 이 배치 안에서 반드시 DONE이나 FAILED로 끝낸다 — RECEIVED(처리권 유효)로 남긴 채 예외를
    // 던지면 그 자리 재시도·재전달 때 tryBeginProcessing이 "처리 중"으로 보고 건너뛰어 메시지가 확인 처리되고, 이벤트는
    // RECEIVED로 멈춘다. 그래서 처리권을 잡는 도중이나 완료 표시 중에 예외가 나도, 잡았지만 아직 끝내지 못한 이벤트를
    // 전부 FAILED로 돌려놓고 던진다(releaseUnsettled). 그 FAILED 기록마저 실패하면(DB 장애) 처리권 만료 뒤 관리자가
    // 재실행·확인 처리한다.
    private void processOutboxBatch(List<OutboxCdcMessage> messages) {
        List<OutboxCdcMessage> acquired = new ArrayList<>();
        Set<UUID> settled = new HashSet<>();
        try {
            for (OutboxCdcMessage message : messages) {
                if (beginProcessing(message)) {
                    acquired.add(message);
                }
            }
            if (acquired.isEmpty()) {
                return;
            }

            Map<OutboxEventType, List<OutboxCdcMessage>> byType = new LinkedHashMap<>();
            acquired.forEach(m -> byType.computeIfAbsent(m.eventType(), k -> new ArrayList<>()).add(m));

            // 한 타입이 실패해도 나머지 타입은 끝까지 처리한다 — 처리권을 잡아 둔 다른 타입까지 처리하지 않고 던지지 않기 위해서다.
            RuntimeException firstFailure = null;
            for (Map.Entry<OutboxEventType, List<OutboxCdcMessage>> entry : byType.entrySet()) {
                try {
                    dispatchOutboxEventType(entry.getKey(), entry.getValue(), settled);
                } catch (RuntimeException e) {
                    if (firstFailure == null) {
                        firstFailure = e;
                    }
                }
            }
            if (firstFailure != null) {
                throw firstFailure;
            }
        } catch (RuntimeException e) {
            releaseUnsettled(acquired, settled, e);
            throw e;
        }
    }

    // 처리권을 잡았지만 DONE/FAILED를 남기지 못한 이벤트를 FAILED로 돌린다. 여기서 또 실패해도 원래 예외를 가리지 않도록
    // 로그만 남긴다(그 이벤트는 처리권 만료 뒤 관리자 재실행·확인 처리 대상).
    private void releaseUnsettled(List<OutboxCdcMessage> acquired, Set<UUID> settled, RuntimeException cause) {
        String reason = "처리권을 놓지 못한 채 중단 - " + describeFailure(cause);
        for (OutboxCdcMessage message : acquired) {
            if (settled.contains(message.eventId())) {
                continue;
            }
            try {
                inboxEventRepository.markFailed(message.eventId(), reason);
            } catch (RuntimeException e) {
                log.error("처리권 반환(FAILED 기록) 실패 - 처리권 만료 뒤 관리자 처리 필요. eventId: {}, reason: {}",
                        message.eventId(), e.getMessage());
            }
        }
    }

    private boolean beginProcessing(OutboxCdcMessage message) {
        boolean shouldProcess = ALARM_TYPES.contains(message.eventType())
                ? beginAlarmProcessing(message)
                : inboxEventRepository.tryBeginProcessing(
                        message.eventId(), message.eventType(), message.payload(), message.occurredAt());
        if (!shouldProcess) {
            log.info("이미 완료됐거나 다른 소비자가 처리 중인 outbox 이벤트, 중복 전달 스킵 - eventId: {}", message.eventId());
        }
        return shouldProcess;
    }

    // 알림 이벤트는 처리권을 처음 잡는 같은 문장에서 알림 기록(inbox id = 알림 id)을 만든다 — 발송보다 기록이 먼저 있어야 기기가
    // 받은 알림의 읽음 여부를 물을 수 있다. 수신자 단위로 바뀌기 전에 적재된 옛 payload는 기록할 내용이 없어 처리권만 잡는다
    // (발송 단계에서 건너뛴다).
    private boolean beginAlarmProcessing(OutboxCdcMessage message) {
        AlarmNotificationEvent alarm = readOutboxPayload(message, AlarmNotificationEvent.class);
        if (!alarm.isComplete()) {
            return inboxEventRepository.tryBeginProcessing(
                    message.eventId(), message.eventType(), message.payload(), message.occurredAt());
        }
        return inboxEventRepository.tryBeginAlarmProcessing(
                message.eventId(), message.eventType(), message.payload(), message.occurredAt(), alarm);
    }

    // FCM 알림 2종 — 이벤트 하나가 수신자 한 명이다(적재하는 쪽이 한 명씩 나눠 담는다).
    private static final Set<OutboxEventType> ALARM_TYPES = EnumSet.of(
            OutboxEventType.TICKET_NOTIFICATION,
            OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION);

    // 외부 API(이니시스·OAuth·메일·Slack)로 상대 시스템의 상태를 바꾸는 타입. 이벤트마다 따로 처리하고 그때그때
    // DONE/FAILED를 남긴다 — 묶음 단위로 남기면 15건 중 5번째가 실패했을 때 이미 호출이 끝난 1~4번까지 FAILED가
    // 되어 재시도 때 외부 호출을 다시 한다. 나머지 타입(DB 갱신이 주인 처리, 캐시 무효화, FCM 발송)은 묶음 전체를
    // 한 번에 처리하고 전원 DONE 또는 전원 FAILED로 남긴다 — 재실행해도 결과가 같거나 묶음 처리 이점이 더 크다.
    private static final Set<OutboxEventType> PER_EVENT_TYPES = EnumSet.of(
            OutboxEventType.MEMBER_DELETE,
            OutboxEventType.PLATFORM_PARTNER_REGISTER,
            OutboxEventType.PLATFORM_PARTNER_UPDATE,
            OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC,
            OutboxEventType.SETTLEMENT_TRANSFER,
            OutboxEventType.MEMBER_REJECTED_MAIL,
            OutboxEventType.TICKET_MAIL,
            OutboxEventType.INQUIRY_CREATED_SLACK,
            OutboxEventType.CREATOR_WHITELIST_BYPASS_SLACK,
            OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
            // 알림 이벤트 하나는 수신자 한 명이다 — 이벤트마다 따로 처리해 한 사람의 실패가 다른 사람의 재발송으로 번지지 않게 한다.
            OutboxEventType.TICKET_NOTIFICATION,
            OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION);

    // 메일 알림 타입 — 한 번만 시도하고 실패해도 다시 시도하지 않는다. FAILED만 남기고 예외를 내보내지 않아 메시지는
    // 확인 처리되고(그 자리 재시도·DLQ 없음), 관리자 재실행 대상도 아니다. 알리려는 내용(주문·가입 심사 결과)은 사용자가
    // 앱·웹에서 다시 찾아볼 수 있어 놓쳐도 되지만, 다시 보내면 같은 메일이 중복으로 간다.
    // FCM 알림(ALARM_TYPES)은 여기 들지 않는다 — 기기가 알림 기록의 읽음 여부로 중복을 거르므로, inbox가 DONE이 될 때까지 다시 보낸다.
    private static final Set<OutboxEventType> ONE_SHOT_TYPES = EnumSet.of(
            OutboxEventType.MEMBER_REJECTED_MAIL,
            OutboxEventType.TICKET_MAIL);

    // 처리 결과(DB 쓰기)와 DONE 표시를 한 트랜잭션으로 묶는 타입. 사용자 로그 bulk insert는 upsert가 아니라, 삽입이
    // 커밋된 뒤 DONE 표시가 실패하면 재시도 때 같은 로그가 한 번 더 들어간다. 같은 DataSource의 JdbcTemplate이라
    // 한 트랜잭션에 묶이고, 둘 중 하나라도 실패하면 삽입까지 롤백돼 재시도가 처음부터 다시 한다.
    private static final Set<OutboxEventType> DONE_IN_SAME_TRANSACTION_TYPES = EnumSet.of(
            OutboxEventType.USER_LOG,
            OutboxEventType.USER_LOG_BATCH);

    // 타입별 하위 배치를 처리한다(묶음/개별 기준은 PER_EVENT_TYPES 참고). 개별 처리 중 실패가 하나라도 있으면
    // 나머지를 끝까지 처리한 뒤 첫 예외를 던져 컨테이너의 batchRetryOperationsInterceptor가 재시도 후 DLX로
    // 보내게 한다 — 재시도 때 DONE은 tryBeginProcessing이 건너뛰고 FAILED만 다시 처리권을 얻는다.
    private void dispatchOutboxEventType(OutboxEventType type, List<OutboxCdcMessage> messages, Set<UUID> settled) {
        if (!PER_EVENT_TYPES.contains(type)) {
            processAndMark(type, messages, settled);
            return;
        }
        RuntimeException firstFailure = null;
        for (OutboxCdcMessage message : messages) {
            try {
                processAndMark(type, List.of(message), settled);
            } catch (RuntimeException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    // 완료 표시까지 성공한 이벤트만 settled에 넣는다 — 표시에 실패한 이벤트는 processOutboxBatch의 releaseUnsettled가
    // 다시 FAILED로 돌린다.
    private void processAndMark(OutboxEventType type, List<OutboxCdcMessage> messages, Set<UUID> settled) {
        try {
            processAndMarkDone(type, messages, settled);
        } catch (Exception e) {
            String reason = describeFailure(e);
            if (ONE_SHOT_TYPES.contains(type)) {
                markFailedWithoutRetry(type, messages, settled, reason);
                return;
            }
            // 재시도마다 남긴다 — DLQ 도착 로그(recordFailedMessage)에는 x-death 사유만 있어 실제 원인(외부 API 응답 등)은 여기서 본다.
            log.warn("outbox 이벤트 처리 실패(재시도 대상) - type: {}, eventIds: {}, reason: {}",
                    type, messages.stream().map(OutboxCdcMessage::eventId).toList(), reason);
            for (OutboxCdcMessage m : messages) {
                if (settled.contains(m.eventId())) {
                    continue;
                }
                try {
                    inboxEventRepository.markFailed(m.eventId(), reason);
                    settled.add(m.eventId());
                } catch (RuntimeException markError) {
                    e.addSuppressed(markError);
                }
            }
            // 지급요청은 같은 요청을 다시 보내면 이중 지급 위험이 있어 재시도하지 않고 바로 DLQ로 보낸다 — 재시도 정책이 이 예외는
            // 다시 시도하지 않는다(RabbitmqConfig). DLQ 소비(recordFailedMessage)가 정산을 FAILED(이니시스 확인요망)로 바꾼다.
            if (type == OutboxEventType.SETTLEMENT_TRANSFER) {
                throw new AmqpRejectAndDontRequeueException("지급요청 실패 - 재시도 없이 DLQ로: " + reason, e);
            }
            if (e instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e);
        }
    }

    // 한 번만 시도하는 알림 타입의 실패 — FAILED를 남기고 예외는 삼킨다. FAILED 기록마저 실패하면 RECEIVED로 남는데, 그래도
    // 다시 시도하지 않는다(처리권 만료 뒤 관리자가 확인 처리).
    private void markFailedWithoutRetry(OutboxEventType type, List<OutboxCdcMessage> messages, Set<UUID> settled, String reason) {
        for (OutboxCdcMessage m : messages) {
            if (settled.contains(m.eventId())) {
                continue;
            }
            log.warn("알림 발송 실패(재시도 없음) - type: {}, eventId: {}, reason: {}", type, m.eventId(), reason);
            try {
                inboxEventRepository.markFailed(m.eventId(), reason);
            } catch (RuntimeException markError) {
                log.error("알림 발송 실패 기록(FAILED) 실패 - RECEIVED로 남는다. eventId: {}, reason: {}",
                        m.eventId(), markError.getMessage());
            }
            settled.add(m.eventId());
        }
    }

    // 처리하고 DONE을 남긴다. DONE_IN_SAME_TRANSACTION_TYPES는 처리와 DONE 표시를 한 트랜잭션으로 묶어, 커밋된 뒤에만
    // settled에 넣는다(롤백되면 DONE도 없으므로 호출부가 FAILED로 돌린다).
    private void processAndMarkDone(OutboxEventType type, List<OutboxCdcMessage> messages, Set<UUID> settled) {
        if (DONE_IN_SAME_TRANSACTION_TYPES.contains(type)) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                processByType(type, messages);
                messages.forEach(m -> inboxEventRepository.markDone(m.eventId()));
            });
            messages.forEach(m -> settled.add(m.eventId()));
            return;
        }
        processByType(type, messages);
        for (OutboxCdcMessage m : messages) {
            inboxEventRepository.markDone(m.eventId());
            settled.add(m.eventId());
        }
    }

    // 관리자 수동 재실행(InboxEventService.retry) 전용 진입점. 큐 재전달과 동시에 같은 이벤트를 돌리지
    // 않도록 FAILED이거나 처리권이 만료된 RECEIVED일 때만 처리권(lease)을 잡고 시작한다 — 처리 중이면 거부한다.
    // 성공하면 DONE, 실패하면 새 failure_reason으로 FAILED를 남기고 예외를 그대로 던진다(호출부
    // InboxEventService.retry가 관리자 API로 그대로 전파해 에러 응답을 준다).
    @Override
    public void retryOutboxEvent(OutboxCdcMessage message) {
        if (!inboxEventRepository.tryAcquireForRetry(message.eventId())) {
            throw new UnsupportedInboxEventRetryException(
                    "다른 소비자가 처리 중(처리권 유효)이거나 이미 끝난 이벤트라 재실행할 수 없습니다. eventId=" + message.eventId());
        }
        try {
            processAndMarkDone(message.eventType(), List.of(message), new HashSet<>());
        } catch (Exception e) {
            try {
                inboxEventRepository.markFailed(message.eventId(), describeFailure(e));
            } catch (RuntimeException markError) {
                // FAILED 기록이 실패하면 RECEIVED(처리권 유효)로 남는다 — 처리권 만료 뒤 다시 재실행할 수 있다. 원래 예외를 가리지 않는다.
                e.addSuppressed(markError);
            }
            if (e instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e);
        }
    }

    // 예외 메시지에 suppressed 메시지까지 붙인다 — 정보등록 INS 거절 뒤 UPD 재시도도 실패하면 UPD 쪽 원인이
    // suppressed로 실려 오기 때문이다(PlatformPartnerClientService). inbox_event.failure_reason에도 그대로 남는다.
    private String describeFailure(Exception e) {
        StringBuilder reason = new StringBuilder(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        for (Throwable suppressed : e.getSuppressed()) {
            reason.append(" | suppressed: ")
                    .append(suppressed.getMessage() != null ? suppressed.getMessage() : suppressed.getClass().getSimpleName());
        }
        return reason.toString();
    }

    // 옛 EventController의 5개 메서드 바디, 그리고 memberEventQueue/ticketNotificationQueue/
    // logQueue/r2UploadQueue/settlementTransferQueue 각각의 배치 컨슈머 바디를 이벤트 타입별
    // 분기로 그대로 모아뒀다. 각 케이스의 원래 위치·재시도 안전성 근거는 흡수되기 전 클래스들
    // (MemberOAuthUnlinkService, S3Service 등)의 주석에 남아 있다.
    private void processByType(OutboxEventType type, List<OutboxCdcMessage> messages) {
        switch (type) {
            case MEMBER_DELETE -> messages.forEach(m -> {
                UserDelEvent event = readOutboxPayload(m, UserDelEvent.class);
                processMemberEvent(new MemberMqEvent(event.memberId(), MemberMqEvent.Type.DELETE, event.markPartnerWithdrawn()));
            });
            case MEMBER_UPDATE -> messages.forEach(m -> {
                MemberUpdateEvent event = readOutboxPayload(m, MemberUpdateEvent.class);
                processMemberEvent(new MemberMqEvent(event.id(), MemberMqEvent.Type.UPDATE));
            });
            case MEMBER_REJECTED_MAIL -> messages.forEach(m -> {
                MemberRejectedMailEvent event = readOutboxPayload(m, MemberRejectedMailEvent.class);
                if (!event.emailNotificationEnabled()) {
                    log.info("이메일 알림 수신 비활성화 - 가입 반려 안내 메일 생략, email:{}", event.email());
                    return;
                }
                mailService.sendMemberRejectMail(event.email(),
                        new MemberRejectMailData(event.nickName(), event.rejectReason()));
            });
            case MAINTENANCE_REDIS_EVICT -> messages.forEach(m -> {
                MaintenanceRedisEvictEvent event = readOutboxPayload(m, MaintenanceRedisEvictEvent.class);
                // 로컬 캐시라 이 이벤트를 소비한 인스턴스 것만 비워진다 — 나머지는 MaintenanceCacheService의
                // 만료 시간 안에 반영된다. 이벤트 타입명(MAINTENANCE_REDIS_EVICT)은 outbox_event에 이미 쌓인 행과
                // 호환되도록 Redis 시절 이름을 그대로 둔다.
                maintenanceCacheService.invalidate(event.targetOs());
            });
            case PLATFORM_PARTNER_REGISTER -> messages.forEach(m -> {
                PlatformPartnerRegistrationEvent event = readOutboxPayload(m, PlatformPartnerRegistrationEvent.class);
                businessAuthService.processRegistration(event.businessAuthId(), event.memberId(), event.partnerName());
            });
            case PLATFORM_PARTNER_UPDATE -> messages.forEach(m -> {
                PlatformPartnerRegistrationEvent event = readOutboxPayload(m, PlatformPartnerRegistrationEvent.class);
                businessAuthService.processUpdate(event.businessAuthId(), event.memberId(), event.partnerName());
            });
            case PLATFORM_PARTNER_CONTACT_SYNC -> messages.forEach(m -> {
                BusinessAuthPartnerContactSyncEvent event =
                        readOutboxPayload(m, BusinessAuthPartnerContactSyncEvent.class);
                businessAuthService.resyncPartnerContactInfo(event.memberId());
            });
            case INQUIRY_CREATED_SLACK -> messages.forEach(m -> {
                InquiryCreatedSlackEvent event = readOutboxPayload(m, InquiryCreatedSlackEvent.class);
                slackService.createSlackMessage(buildInquirySlackMsg(event));
            });
            case CREATOR_WHITELIST_BYPASS_SLACK -> messages.forEach(m -> {
                CreatorWhitelistBypassSlackEvent event =
                        readOutboxPayload(m, CreatorWhitelistBypassSlackEvent.class);
                slackService.createSlackMessage(buildCreatorWhitelistBypassSlackMsg(event));
            });
            case PAYMENT_WEBHOOK_REORDER_SLACK -> messages.forEach(m -> {
                PaymentWebhookReorderSlackEvent event =
                        readOutboxPayload(m, PaymentWebhookReorderSlackEvent.class);
                slackService.createSlackMessage(buildPaymentWebhookReorderSlackMsg(event));
            });
            // 발송에 실패하면 예외로 FAILED를 남기고 재시도 → DLQ로 간다. 재시도는 처리권을 다시 잡아도 알림 기록을 새로 만들지 않는다.
            case TICKET_NOTIFICATION, PERFORMANCE_NOTICE_NOTIFICATION -> messages.forEach(this::sendAlarm);
            case USER_LOG -> {
                List<UserLog> logs = messages.stream()
                        .map(m -> readOutboxPayload(m, UserLog.class))
                        .toList();
                userLogJdbcRepository.bulkInsert(logs);
                log.info("UserLog bulk insert 완료: {}건", logs.size());
            }
            // UserLogFlushService가 Redis 버퍼를 묶음으로 적재한 이벤트 — payload가 UserLog 목록이라 펼쳐서 같은 bulk insert를 쓴다.
            case USER_LOG_BATCH -> {
                List<UserLog> logs = messages.stream()
                        .flatMap(m -> java.util.Arrays.stream(readOutboxPayload(m, UserLog[].class)))
                        .toList();
                userLogJdbcRepository.bulkInsert(logs);
                log.info("UserLog 묶음 bulk insert 완료: {}건(이벤트 {}개)", logs.size(), messages.size());
            }
            case R2_OBJECT_UPLOAD -> {
                List<String> keys = messages.stream()
                        .map(m -> readOutboxPayload(m, R2ObjectUploadEvent.class).key())
                        .toList();
                s3Service.confirmUploads(keys);
            }
            // 캐시 전체를 비우므로 같은 배치에 여러 건이 와도 한 번이면 된다.
            case FESTIVAL_CARD_CACHE_EVICT -> festivalCardCacheService.invalidateAll();
            case PERFORMANCE_DETAIL_CACHE_EVICT -> messages.forEach(m -> {
                PerformanceDetailCacheEvictEvent event = readOutboxPayload(m, PerformanceDetailCacheEvictEvent.class);
                performanceDetailCacheService.invalidate(event.performanceId());
            });
            case CONSENT_DOCUMENT_CACHE_EVICT -> messages.forEach(m -> {
                ConsentDocumentCacheEvictEvent event = readOutboxPayload(m, ConsentDocumentCacheEvictEvent.class);
                consentDocumentRedisService.evictCurrentDocuments(event.generation());
            });
            case URGENT_NOTICE_CACHE_EVICT -> messages.forEach(m -> noticeRedisService.evictUrgentNotice());
            case PERFORMANCE_AUTOCOMPLETE_SYNC -> messages.forEach(m -> {
                PerformanceAutoCompleteSyncEvent event = readOutboxPayload(m, PerformanceAutoCompleteSyncEvent.class);
                performanceAutoCompleteSyncService.sync(event.performanceId());
            });
            // 거절·통신 오류는 예외로 올라와 재시도 없이 DLQ로 간다(processAndMark). DLQ 소비가 정산을 FAILED로 바꾼다.
            case SETTLEMENT_TRANSFER -> messages.forEach(m -> {
                SettlementTransferEvent event = readOutboxPayload(m, SettlementTransferEvent.class);
                settlementTransferService.processTransfer(event.settlementId(), event.requestId());
            });
            case TICKET_MAIL -> messages.forEach(m -> {
                TicketMailEvent event = readOutboxPayload(m, TicketMailEvent.class);
                mailService.sendTicketMail(event.mailType(), event.email(), new TicketMailData(
                        event.nickName(), event.performanceTitle(), event.showDateTime(), event.amount(),
                        event.reservationNumber(), event.buyerName(), event.venueName(), event.ticketCount(),
                        event.discountName(), event.paymentMethod(), event.occurredAt(),
                        event.originalAmount(), event.discountAmount(), event.paidAmount()));
            });
        }
    }

    // 알림 기록 id는 inbox 행 id와 같다(beginAlarmProcessing). 옛 payload(수신자·문구 없음)는 보낼 대상이 없어 건너뛰고 DONE으로 끝낸다.
    private void sendAlarm(OutboxCdcMessage message) {
        AlarmNotificationEvent event = readOutboxPayload(message, AlarmNotificationEvent.class);
        if (!event.isComplete()) {
            log.warn("수신자 단위로 바뀌기 전 알림 payload - 발송 생략, eventId: {}", message.eventId());
            return;
        }
        Long alarmId = inboxEventRepository.findIdByEventId(message.eventId())
                .orElseThrow(() -> new IllegalStateException("알림 inbox 행이 없습니다 - eventId: " + message.eventId()));
        fcmNotificationSender.sendAlarm(event, alarmId);
    }

    // 옛 InquiryService.buildInquirySlackMsg()를 그대로 옮겼다 — Inquiry/Member 엔티티를 다시
    // 참조하지 않고 이벤트에 실려온 원시 값만으로 조립한다.
    private SlackMsgDto buildInquirySlackMsg(InquiryCreatedSlackEvent event) {
        String refInfo = event.inquiryRefId() != null
                ? String.format("\n연관 ID: %d", event.inquiryRefId())
                : "";
        return SlackMsgDto.builder()
                .subject(String.format("[문의 접수] %s", event.inquiryType().name()))
                .content(String.format(
                        "문의 ID: %d\n유형: %s\n제목: %s\n작성자: %s (%s)%s",
                        event.inquiryId(),
                        event.inquiryType().name(),
                        event.title(),
                        event.writerNickName(),
                        event.writerEmail(),
                        refInfo
                ))
                .createAt(event.createdAt())
                .build();
    }

    // 승인 대기(PENDING + Inquiry) 절차 없이 바로 COMPLETE 처리된 창작자 가입을 참고용으로만
    // 관리자 Slack 채널에 알린다 — 액션이 필요 없는 FYI 메시지라 Inquiry 문의 알림과 제목/문구를
    // 구분한다.
    private SlackMsgDto buildCreatorWhitelistBypassSlackMsg(CreatorWhitelistBypassSlackEvent event) {
        return SlackMsgDto.builder()
                .subject("[창작자 가입] 화이트리스트 미등록 도메인 - 자동 승인됨")
                .content(String.format(
                        "회원 ID: %d\n닉네임: %s\n이메일: %s\n승인 절차 없이 자동으로 가입이 완료되었습니다.",
                        event.memberId(),
                        event.nickName(),
                        event.email()
                ))
                .createAt(event.createdAt())
                .build();
    }

    // 상태를 자동으로 되돌리지 않는 건이라(PaymentWebhookService.verifyPaidAfterFinalized) 관리자가 PortOne 결제와
    // 주문을 대조해 정산·환불을 직접 처리하도록, 주문 ID·확정 상태·뒤늦은 웹훅 타입·PG사 발생 시각·감지 시각을 함께 보낸다.
    // PG사 발생 시각이 없는 이벤트(필드 추가 전 적재분, 본문에 timestamp 누락)도 알림은 그대로 보내고 누락만 표시한다.
    // 같은 이벤트를 PENDING 만료 위임 안내(금액 불일치·Failed 웹훅)와 FAIL 후 취소 보고 불일치에도 재사용하므로,
    // 이벤트 필드를 늘리지 않고 웹훅 타입·주문 상태 조합으로 제목·안내 문구만 나눈다.
    private SlackMsgDto buildPaymentWebhookReorderSlackMsg(PaymentWebhookReorderSlackEvent event) {
        String pgTimestamp = event.pgTimestamp() != null ? event.pgTimestamp() : "(누락)";
        String subject;
        String guidance;
        if ("Transaction.Paid".equals(event.webhookType()) && event.orderStatus() == TicketOrderStatus.PENDING) {
            subject = "[결제 웹훅] 결제 금액 불일치 - PENDING 만료 처리에 위임됨";
            guidance = "결제 금액이 주문 금액과 일치하지 않아 확정하지 않았습니다. " +
                    "PENDING 만료 처리(딜레이큐/배치)가 PortOne 취소와 FAIL 확정을 진행합니다.";
        } else if ("Transaction.Failed".equals(event.webhookType())) {
            subject = "[결제 웹훅] Transaction.Failed 수신 - PENDING 만료 처리에 위임됨";
            guidance = "Transaction.Failed 웹훅을 수신했습니다. 주문 상태는 바꾸지 않았으며 " +
                    "PENDING 만료 처리(딜레이큐/배치)가 정리합니다.";
        } else if ("Transaction.Cancelled".equals(event.webhookType()) && event.orderStatus() == TicketOrderStatus.FAIL) {
            subject = "[결제 웹훅] 상태 불일치 의심 - 수동 확인 필요";
            guidance = "주문은 이미 FAIL로 확정됐으나 PortOne은 취소 완료를 보고했습니다. 정산·환불을 확인해 주세요.";
        } else {
            subject = "[결제 웹훅] 순서 역전 의심 - 수동 확인 필요";
            guidance = String.format("주문은 이미 %s로 확정됐으나 PortOne은 결제 완료를 보고했습니다. 정산·환불을 확인해 주세요.",
                    event.orderStatus());
        }
        return SlackMsgDto.builder()
                .subject(subject)
                .content(String.format(
                        "주문 ID: %d\n주문 상태: %s\n도착한 웹훅: %s\nPG사 발생 시각: %s\n감지 시각: %s\n%s",
                        event.orderId(),
                        event.orderStatus(),
                        event.webhookType(),
                        pgTimestamp,
                        event.detectedAt(),
                        guidance
                ))
                .createAt(event.detectedAt())
                .build();
    }

    private <T> T readOutboxPayload(OutboxCdcMessage message, Class<T> type) {
        try {
            return objectMapper.readValue(message.payload(), type);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "outbox 이벤트 payload 역직렬화에 실패했습니다 - eventId: " + message.eventId(), e);
        }
    }

    // 옛 memberEventQueue 컨슈머 바디 — 회원 update/delete 처리. DELETE 분기는 공연 정리
    // (closePerformancesByMember — 공연은 남기고 일정만 지움)를 가장 먼저 수행한다 — 공연 1건이라도 정리에 실패하면 그 즉시
    // 예외가 전파되어(더 이상 내부에서 흡수하지 않는다) Redis 로그아웃/이니시스 파트너 탈퇴 표시까지
    // 도달하지 않는다. 이니시스 파트너는 삭제하지 않고 상호명에 탈퇴 표시를 붙여 다시 등록한다 — 탈퇴 전에 생긴
    // 정산을 그대로 지급요청할 수 있어야 해서, 실제 삭제는 관리자가 이니시스 관리자 화면에서 한다.
    // 두 단계(공연정리/로그아웃) 모두 재시도(=이벤트 재전달)에 안전하다 — closePerformancesByMember는
    // 이미 지운 일정을 건너뛰고, 로그아웃은 Redis 키 삭제라 멱등이다.
    // OAuth unlink는 로그아웃 다음, 파트너 탈퇴 표시 앞이다. 예전엔 탈퇴 회원 재로그인 시 복구하는 정책 때문에
    // 보류했으나, member row를 하드 삭제하면서 복구가 없어져 다시 켰다. unlink는 저장된 provider 토큰
    // (member row)을 읽어야 하므로 purgeMember보다 반드시 먼저다. 일시 실패(RETRYABLE_FAILURE)만 예외를
    // 던져 이벤트 전체를 재시도시키고, 재시도 때 이미 끊긴 연동은 ALREADY_INVALID로 그냥 넘어간다.
    // member row 하드 삭제(purgeMember)는 맨 마지막이다 — unlink/파트너 탈퇴 표시가 member·계좌 인증 행을 다시
    // 읽어야 하고, 앞 단계가 실패해 재시도될 때도 회원 정보가 남아 있어야 한다. purgeMember도 이미 지워진
    // 회원이면 그대로 끝나므로 재시도에 안전하다.
    private void processMemberEvent(MemberMqEvent event) {
        switch (event.type()) {
            case DELETE -> {
                performanceUpdateService.closePerformancesByMember(event.memberId());
                // 탈퇴는 계정 자체가 사라지는 예외 케이스라, 요청한 기기만 지우는 일반 로그아웃과 달리
                // 그 회원의 모든 기기 세션을 한 번에 정리한다(task.md 8번 후속 결정).
                redisUserInfoService.logOutAllDevices(event.memberId());
                memberOAuthUnlinkService.unlink(event.memberId());
                // markPartnerWithdrawn 여부는 발행 시점(MemberService.delete)에 이미 판별되어 실려 온다 —
                // 여기서 회원/사업자인증 여부를 다시 DB로 조회하지 않는다.
                if (event.markPartnerWithdrawn()) {
                    platformPartnerClientService.markPartnerWithdrawn(event.memberId());
                }
                memberWithdrawalCleanupService.purgeMember(event.memberId());
                log.info("회원 탈퇴 후처리 완료 - memberId: {}", event.memberId());
            }
            // 캐시를 DB 값으로 다시 채우지 않고 지우기만 한다 — 다음 요청에서 JwtAuthFilter가 DB로 다시 채운다.
            case UPDATE -> redisUserInfoService.evictMemberInfo(event.memberId());
        }
    }

    // DLQ는 재시도가 모두 소진된 메시지의 마지막 도착지 — 여기서 다시 던지면 갈 곳이 없으므로,
    // 메시지 처리 실패는 여기서 흡수(로그만)한다. 메시지마다 inbox(·정산) 확정 트랜잭션이 따로라 묶어 받을 이점이 없고,
    // 배치로 받으면 한 묶음이 끝날 때까지 앞 메시지의 확인(ack)이 늦어져 그 사이 소비자가 죽으면 이미 기록한 메시지까지
    // 다시 받는다. 그래서 1건씩 받는다.
    public void createBasicSetting() {
        Queue dlQueue = createDlq();
        Binding binding = BindingBuilder.bind(dlQueue)
                .to(createDlx())
                .with(MqConstants.DLQ_NAME);
        rabbitAdmin.declareBinding(binding);

        ChannelAwareMessageListener messageListener = (message, channel) -> {
            try {
                recordFailedMessage(message);
            } catch (RuntimeException e) {
                log.error("DLQ 메시지 기록 실패 - {}", e.getMessage(), e);
            }
        };

        startSingleMessageContainer(MqConstants.DLQ_NAME, messageListener, DLQ_CONSUMERS, DLQ_CONSUMERS,
                SINGLE_MESSAGE_PREFETCH);
    }

    private void recordFailedMessage(Message message) {
        String originQueue = resolveOriginQueue(message);
        String failureReason = resolveFailureReason(message);

        if (MqConstants.isOutboxQueue(originQueue)) {
            recordDeadLetteredOutboxEvent(message, failureReason);
            return;
        }

        // x-death 헤더가 없는 메시지 — 브로커의 dead-letter 메커니즘을 거치지 않고 앱이 DLX/DLQ로 직접 발행한
        // 경우다. 예전엔 FcmNotificationSender가 FCM 실패 이벤트를 이렇게 보냈는데, 지금은 알림 실패를 다시 보내지
        // 않고 알림 이벤트의 inbox FAILED로만 남기므로 새로 생기지 않는다 — 배포 전에 DLQ에
        // 쌓인 메시지만 여기로 온다. 대응하는 outbox_event/inbox_event row가 없으므로 새 event_id를 발급해 즉시 FAILED row 하나를 남긴다.
        UUID syntheticEventId = UUID.randomUUID();
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        inboxEventRepository.recordDirectFailure(
                syntheticEventId, OutboxEventType.TICKET_NOTIFICATION, payload, failureReason);
        log.error("outbox를 거치지 않은 DLQ 메시지 기록 - originQueue: {}, reason: {}", originQueue, failureReason);
    }

    // 처리 실패 시점에 대개 inbox가 이미 FAILED지만, 소비자가 처리 도중 죽었거나 FAILED 기록마저 실패하면 RECEIVED로 남는다.
    // DLQ 도착을 마지막 확정 지점으로 삼아 여기서 다시 FAILED로 맞춘다. 지급요청은 같은 자리에서 정산도 FAILED(이니시스
    // 확인요망)로 바꾼다 — 이니시스에 실제로 접수됐는지 모르는 상태라 관리자가 이니시스 송금결과와 대조해야 한다.
    // 이벤트 id·타입은 헤더(biz-id, event-type)에서 먼저 읽는다 — 본문이 깨졌거나 너무 커서 역직렬화가 실패해도 inbox를
    // FAILED로 확정할 수 있다. 헤더가 없는 메시지(헤더를 싣기 전 발행분)만 본문을 해석한다.
    private void recordDeadLetteredOutboxEvent(Message message, String failureReason) {
        UUID eventId = resolveBizId(message);
        OutboxEventType eventType = resolveEventTypeHeader(message);
        if (eventId == null || eventType == null) {
            OutboxCdcMessage event = readDeadLetteredBody(message, failureReason);
            if (event == null) {
                return;
            }
            eventId = event.eventId();
            eventType = event.eventType();
        }
        if (eventType == OutboxEventType.SETTLEMENT_TRANSFER) {
            recordDeadLetteredTransfer(message, eventId, failureReason);
            return;
        }
        inboxEventRepository.markDeadLettered(eventId, "DLQ 도착(" + failureReason + ")");
        log.warn("outbox 이벤트가 재시도 소진 후 DLQ에 도달 - type: {}, eventId: {}, reason: {}",
                eventType, eventId, failureReason);
    }

    // 지급요청은 정산 id·요청 id가 payload에만 있어 본문을 해석해야 한다. DLQ 메시지 바디가 깨져 있어도 eventId는
    // outbox_event.event_id와 같은 값이라, 그 row의 원본 payload로 복구한다 — outbox_event는 정산을 PROCESSING으로
    // 바꾸는 DB 트랜잭션 안에서 쓰인 값이라 전송 중 바이트 손상과 무관하다. 그래도 복구에 실패하면(row 자체가 없음 등)
    // inbox는 FAILED로만 확정해 관리자 조회에 남긴다 — 정산 상태는 바꾸지 못하므로 관리자가 이니시스 송금결과와
    // 직접 대조해야 한다.
    // 지급요청의 inbox FAILED와 정산 FAILED는 한 트랜잭션으로 묶는다 — 따로 커밋하면 inbox만 FAILED가 되고 정산은
    // PROCESSING으로 남는 경우가 생기는데, DLQ 메시지는 다시 오지 않아 그 정산을 FAILED로 바꿀 기회가 없다.
    private void recordDeadLetteredTransfer(Message message, UUID eventId, String failureReason) {
        String note = "[지급요청 확인요망] DLQ 도착(" + failureReason + ")";
        OutboxCdcMessage event = readDeadLetteredBody(message, failureReason);
        if (event == null) {
            event = recoverFromOutboxEvent(eventId);
        }
        if (event == null) {
            inboxEventRepository.markDeadLettered(eventId, note + " 본문 해석 실패 - 정산 상태 수동 확인 필요");
            log.error("지급요청 DLQ 도착, 본문 해석 실패로 정산 상태를 바꾸지 못함 - eventId: {}", eventId);
            return;
        }
        SettlementTransferEvent transfer = readOutboxPayload(event, SettlementTransferEvent.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            String reason = inboxEventRepository.markDeadLettered(eventId, note).orElse(note);
            settlementTransferService.markNeedsInicisCheck(transfer.settlementId(), transfer.requestId(), reason);
        });
        log.error("지급요청 DLQ 도착 - 정산 FAILED(이니시스 확인요망). settlementId: {}, eventId: {}",
                transfer.settlementId(), eventId);
    }

    // outbox_event는 발행 후에도 지우지 않고 publishedAt만 채우므로(cleanup 배치 없음), eventId로 언제든 원본을
    // 다시 읽을 수 있다. DLQ 메시지 바디 손상 복구 전용 — 정상 처리 경로(processByType)는 쓰지 않는다.
    private OutboxCdcMessage recoverFromOutboxEvent(UUID eventId) {
        return outboxEventRepository.findByEventId(eventId)
                .map(e -> new OutboxCdcMessage(e.getEventId(), e.getEventType(), e.getPayload(), e.getOccurredAt()))
                .orElse(null);
    }

    // 본문을 OutboxCdcMessage로 해석한다. 실패하거나 이벤트 id가 없으면 로그만 남기고 null.
    private OutboxCdcMessage readDeadLetteredBody(Message message, String failureReason) {
        OutboxCdcMessage event;
        try {
            event = objectMapper.readValue(message.getBody(), OutboxCdcMessage.class);
        } catch (IOException e) {
            log.error("DLQ 도착 outbox 메시지 해석 실패 - reason: {}, error: {}", failureReason, e.getMessage());
            return null;
        }
        if (event == null || event.eventId() == null) {
            log.error("DLQ 도착 outbox 메시지에 이벤트 id가 없음 - reason: {}", failureReason);
            return null;
        }
        return event;
    }

    private UUID resolveBizId(Message message) {
        Object value = message.getMessageProperties().getHeaders().get(MqConstants.BIZ_ID_HEADER);
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value.toString());
        } catch (IllegalArgumentException e) {
            log.warn("DLQ 메시지의 biz-id 헤더 형식이 잘못됨 - 본문으로 대신 해석. value: {}", value);
            return null;
        }
    }

    private OutboxEventType resolveEventTypeHeader(Message message) {
        Object value = message.getMessageProperties().getHeaders().get(MqConstants.EVENT_TYPE_HEADER);
        if (value == null) {
            return null;
        }
        try {
            return OutboxEventType.valueOf(value.toString());
        } catch (IllegalArgumentException e) {
            log.warn("DLQ 메시지의 event-type 헤더 값을 알 수 없음 - 본문으로 대신 해석. value: {}", value);
            return null;
        }
    }

    // RabbitMQ가 dead-letter 처리 시 자동으로 채우는 x-death 헤더에서 원본 큐 이름을 꺼낸다.
    @SuppressWarnings("unchecked")
    private String resolveOriginQueue(Message message) {
        Object xDeath = message.getMessageProperties().getHeaders().get("x-death");
        if (xDeath instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            Object queue = first.get("queue");
            if (queue != null) return queue.toString();
        }
        return "UNKNOWN";
    }

    // x-death 헤더의 reason/count(재시도 횟수)를 조합해 실패 사유를 기록한다.
    private String resolveFailureReason(Message message) {
        Object xDeath = message.getMessageProperties().getHeaders().get("x-death");
        if (xDeath instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            return "reason=" + first.get("reason") + ", retryCount=" + first.get("count");
        }
        return "reason=unknown (x-death 헤더 없음)";
    }

    private void startSingleMessageContainer(String queueName, ChannelAwareMessageListener listener,
                                             int concurrentConsumers, int maxConcurrentConsumers, int prefetch) {
        SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
        container.setMessageListener(listener);
        container.addQueueNames(queueName);
        container.setPrefetchCount(prefetch);
        container.setAcknowledgeMode(AcknowledgeMode.AUTO);
        container.setAdviceChain(batchRetryOperationsInterceptor);
        container.setConcurrentConsumers(concurrentConsumers);
        container.setMaxConcurrentConsumers(maxConcurrentConsumers);
        container.setConsumerBatchEnabled(false);
        container.setRecoveryInterval(30000L);
        container.start();
        map.put(queueName, container);
    }

    private void startContainer(String queueName, ChannelAwareBatchMessageListener listener,
                                int concurrentConsumers, int maxConcurrentConsumers, int batchSize, int prefetch) {
        SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
        container.setMessageListener(listener);
        container.addQueueNames(queueName);
        container.setPrefetchCount(prefetch);
        container.setAcknowledgeMode(AcknowledgeMode.AUTO);
        container.setAdviceChain(batchRetryOperationsInterceptor);
        container.setConcurrentConsumers(concurrentConsumers);
        container.setMaxConcurrentConsumers(maxConcurrentConsumers);
        container.setConsumerBatchEnabled(true);
        container.setReceiveTimeout(2000L);
        container.setBatchSize(batchSize);
        container.setRecoveryInterval(30000L);
        container.start();
        map.put(queueName, container);
    }

    // quorum 큐로 선언한다 — 소비자 프로세스가 처리 도중 죽으면(OOM·강제 종료) 앱 안의 재시도 횟수
    // (batchRetryOperationsInterceptor)도 함께 사라져, 메시지가 큐로 돌아와 같은 죽음을 끝없이 반복할 수 있다. quorum 큐는
    // 브로커가 전달 횟수를 세므로 반환이 한도(x-delivery-limit)를 넘으면 앱 상태와 상관없이 DLX로 보낸다. 앱 재시도가 소진된
    // 실패는 reject(requeue=false)라 이 한도와 상관없이 곧바로 DLX로 간다.
    // 같은 이름의 classic 큐가 이미 있으면 브로커가 선언을 거부한다(큐 종류는 바꿀 수 없음). 그때 기동을 막지 않고 기존 큐를
    // 그대로 소비한다 — 큐를 비운 뒤 삭제하고 재기동해야 quorum으로 바뀐다.
    private Queue createOutboxQueue(String queueName) {
        Queue queue = QueueBuilder.durable(queueName)
                .quorum()
                .deliveryLimit(MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT)
                .deadLetterExchange(MqConstants.DLX_NAME)
                .deadLetterRoutingKey(MqConstants.DLQ_NAME)
                .build();
        try {
            rabbitAdmin.declareQueue(queue);
        } catch (AmqpException e) {
            log.error("outbox 큐를 quorum으로 선언하지 못해 기존 큐를 그대로 소비한다 - 큐를 비우고 삭제한 뒤 재기동 필요. queue: {}, reason: {}",
                    queueName, e.getMessage());
        }
        return queue;
    }

    // 옛 단일 큐는 남은 메시지만 비우고 지울 큐라 classic 그대로 둔다 — quorum으로 바꾸려면 쌓인 메시지째 큐를 지워야 한다.
    private Queue createLegacyOutboxQueue(String queueName) {
        Map<String, Object> args = new HashMap<>();
        args.put("x-dead-letter-exchange", MqConstants.DLX_NAME);
        args.put("x-dead-letter-routing-key", MqConstants.DLQ_NAME);
        Queue queue = new Queue(queueName, true, false, false, args);
        rabbitAdmin.declareQueue(queue);
        return queue;
    }

    private DirectExchange createOutboxEventExchange() {
        DirectExchange directExchange = new DirectExchange(MqConstants.OUTBOX_EVENT_EXCHANGE, true, false);
        rabbitAdmin.declareExchange(directExchange);
        return directExchange;
    }

    public Queue createDlq() {
        Queue queue = new Queue(MqConstants.DLQ_NAME, true, false, false);
        rabbitAdmin.declareQueue(queue);
        return queue;
    }

    public DirectExchange createDlx() {
        DirectExchange directExchange = new DirectExchange(MqConstants.DLX_NAME, true, false);
        rabbitAdmin.declareExchange(directExchange);
        return directExchange;
    }
}
