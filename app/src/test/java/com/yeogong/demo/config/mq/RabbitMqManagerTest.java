package com.yeogong.demo.config.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.slack.SlackMsgDto;
import com.yeogong.demo.slack.SlackService;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.repository.UserLogJdbcRepository;
import com.yeogong.demo.event.event.BusinessAuthPartnerContactSyncEvent;
import com.yeogong.demo.event.event.InquiryCreatedSlackEvent;
import com.yeogong.demo.event.event.MaintenanceRedisEvictEvent;
import com.yeogong.demo.event.event.MemberRejectedMailEvent;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import com.yeogong.demo.event.event.PerformanceDetailCacheEvictEvent;
import com.yeogong.demo.event.event.PlatformPartnerRegistrationEvent;
import com.yeogong.demo.event.event.UserDelEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.alarm.AlarmSourceType;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.inquiry.InquiryType;
import com.yeogong.demo.event.event.TicketMailEvent;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.MemberRejectMailData;
import com.yeogong.demo.mail.domain.TicketMailData;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.event.MemberMqEvent;
import com.yeogong.demo.member.service.MemberOAuthUnlinkService;
import com.yeogong.demo.member.service.MemberWithdrawalCleanupService;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import com.yeogong.demo.payment.service.PlatformPartnerClientService;
import com.yeogong.demo.performance.service.PerformanceDetailCacheService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import com.yeogong.demo.s3file.service.S3Service;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.event.event.PerformanceAutoCompleteSyncEvent;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.performance.service.PerformanceAutoCompleteSyncService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RabbitMqManagerTest {

    @Mock private CachingConnectionFactory connectionFactory;
    @Mock private RabbitAdmin rabbitAdmin;
    @Mock private ObjectMapper objectMapper;
    @Mock private RetryOperationsInterceptor batchRetryOperationsInterceptor;
    @Mock private FcmNotificationSender fcmNotificationSender;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private PerformanceUpdateService performanceUpdateService;
    @Mock private PlatformPartnerClientService platformPartnerClientService;
    @Mock private S3Service s3Service;
    @Mock private MemberOAuthUnlinkService memberOAuthUnlinkService;
    @Mock private MemberWithdrawalCleanupService memberWithdrawalCleanupService;
    @Mock private UserLogJdbcRepository userLogJdbcRepository;
    @Mock private MailService mailService;
    @Mock private MaintenanceCacheService maintenanceCacheService;
    @Mock private InboxEventRepository inboxEventRepository;
    @Mock private BusinessAuthService businessAuthService;
    @Mock private SlackService slackService;
    @Mock private PerformanceDetailCacheService performanceDetailCacheService;
    @Mock private NoticeRedisService noticeRedisService;
    @Mock private PerformanceAutoCompleteSyncService performanceAutoCompleteSyncService;
    @Mock private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @InjectMocks private RabbitMqManager rabbitMqManager;

    @Test
    @DisplayName("DELETE 타입 이벤트 처리 시 Redis 로그아웃과 공연 정리가 호출된다 (markPartnerWithdrawn=false면 PortOne 호출은 없음)")
    void processMemberEvent_delete_callsLogoutAndPerformanceCleanup() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, false);

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event);

        verify(redisUserInfoService).logOutAllDevices(7L);
        verify(performanceUpdateService).closePerformancesByMember(7L);
        verify(platformPartnerClientService, never()).markPartnerWithdrawn(any());
        verify(redisUserInfoService, never()).evictMemberInfo(any());
    }

    @Test
    @DisplayName("markPartnerWithdrawn=true인 DELETE 이벤트는 DB 재조회 없이 memberId로 바로 이니시스 파트너에 탈퇴 표시를 한다")
    void processMemberEvent_delete_markPartnerWithdrawnTrue_marksWithoutDbLookup() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, true);

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event);

        verify(platformPartnerClientService).markPartnerWithdrawn(7L);
    }

    @Test
    @DisplayName("DELETE 처리는 공연 정리 → 로그아웃 → OAuth unlink → 파트너 탈퇴 표시가 모두 끝난 뒤 마지막에 member row를 하드 삭제한다")
    void processMemberEvent_delete_purgesMemberLast() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, true);

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event);

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(performanceUpdateService, redisUserInfoService,
                memberOAuthUnlinkService, platformPartnerClientService, memberWithdrawalCleanupService);
        inOrder.verify(performanceUpdateService).closePerformancesByMember(7L);
        inOrder.verify(redisUserInfoService).logOutAllDevices(7L);
        inOrder.verify(memberOAuthUnlinkService).unlink(7L);
        inOrder.verify(platformPartnerClientService).markPartnerWithdrawn(7L);
        inOrder.verify(memberWithdrawalCleanupService).purgeMember(7L);
    }

    @Test
    @DisplayName("OAuth unlink가 일시 실패하면 member row를 지우지 않는다 — 재시도 때 저장된 provider 토큰을 다시 읽어야 한다")
    void processMemberEvent_delete_unlinkFails_doesNotPurge() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, false);
        org.mockito.Mockito.doThrow(new com.yeogong.demo.exception.OAuthUnlinkRetryableException("KAKAO unlink 실패"))
                .when(memberOAuthUnlinkService).unlink(7L);

        assertThatThrownBy(() ->
                ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event)
        ).isInstanceOf(com.yeogong.demo.exception.OAuthUnlinkRetryableException.class);

        verify(memberWithdrawalCleanupService, never()).purgeMember(any());
    }

    @Test
    @DisplayName("파트너 탈퇴 표시가 실패하면 member row를 지우지 않는다 — 재시도 때 파트너 탈퇴 표시가 회원 정보를 다시 읽어야 한다")
    void processMemberEvent_delete_archiveFails_doesNotPurge() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, true);
        org.mockito.Mockito.doThrow(new RuntimeException("이니시스 장애"))
                .when(platformPartnerClientService).markPartnerWithdrawn(7L);

        assertThatThrownBy(() ->
                ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event)
        ).isInstanceOf(RuntimeException.class);

        verify(memberWithdrawalCleanupService, never()).purgeMember(any());
    }

    @Test
    @DisplayName("DELETE 처리 중 공연 정리가 실패하면 예외가 전파되어 재시도(DLX)로 이어지고, 로그아웃/파트너 탈퇴 표시는 시도되지 않는다")
    void processMemberEvent_delete_performanceCleanupFails_propagatesExceptionForRetry() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, true);
        org.mockito.Mockito.doThrow(new RuntimeException("공연 삭제 실패"))
                .when(performanceUpdateService).closePerformancesByMember(7L);

        assertThatThrownBy(() ->
                ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event)
        ).isInstanceOf(RuntimeException.class)
                .hasMessageContaining("공연 삭제 실패");

        verify(redisUserInfoService, never()).logOutAllDevices(any());
        verify(platformPartnerClientService, never()).markPartnerWithdrawn(any());
    }

    @Test
    @DisplayName("DELETE 처리 중 Redis 로그아웃이 실패하면(공연 정리는 이미 끝난 뒤) 예외가 전파되어 파트너 탈퇴 표시는 시도되지 않는다")
    void processMemberEvent_delete_logoutFails_propagatesExceptionForRetry() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.DELETE, true);
        org.mockito.Mockito.doThrow(new RuntimeException("Redis 연결 실패"))
                .when(redisUserInfoService).logOutAllDevices(7L);

        assertThatThrownBy(() ->
                ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event)
        ).isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Redis 연결 실패");

        verify(performanceUpdateService).closePerformancesByMember(7L);
        verify(platformPartnerClientService, never()).markPartnerWithdrawn(any());
    }

    @Test
    @DisplayName("UPDATE 타입 이벤트 처리 시 회원 캐시 무효화만 호출되고 탈퇴 처리는 호출되지 않는다")
    void processMemberEvent_update_evictsCacheOnly() {
        MemberMqEvent event = new MemberMqEvent(7L, MemberMqEvent.Type.UPDATE);

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "processMemberEvent", event);

        verify(redisUserInfoService).evictMemberInfo(7L);
        verify(redisUserInfoService, never()).logOutAllDevices(any());
        verify(performanceUpdateService, never()).closePerformancesByMember(any());
        verify(platformPartnerClientService, never()).markPartnerWithdrawn(any());
    }

    // ════════════════════════════════════════════════════════════════════
    //  processOutboxBatch — outboxEventQueue 소비 로직. 예전에 memberEventQueue/
    //  ticketNotificationQueue/logQueue/r2UploadQueue/settlementTransferQueue로 forward하던 5개
    //  다운스트림 큐가 전부 이 안으로 직접 흡수됐다(docs/OUTBOX_CDC_FLOW_DEV.md 참고).
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("processOutboxBatch — 이벤트 타입별 분기 처리 + inbox 중복 실행 방지")
    class ProcessOutboxBatchTests {

        @Test
        @DisplayName("이미 DONE으로 완료된 이벤트가 재전달되면(tryBeginProcessing=false) 아무 처리도 하지 않는다")
        void alreadyDone_skipsProcessing() {
            OutboxCdcMessage message = buildMessage(OutboxEventType.MEMBER_UPDATE, "{}");
            when(inboxEventRepository.tryBeginProcessing(
                    message.eventId(), message.eventType(), message.payload(), message.occurredAt()))
                    .thenReturn(false);

            processBatch(message);

            verify(redisUserInfoService, never()).evictMemberInfo(any());
            verify(inboxEventRepository, never()).markDone(any());
            verify(inboxEventRepository, never()).markFailed(any(), any());
        }

        @Test
        @DisplayName("MEMBER_DELETE 이벤트는 processMemberEvent의 DELETE 분기를 그대로 태우고 markDone한다")
        void memberDelete_callsProcessMemberEvent() {
            UserDelEvent event = new UserDelEvent(42L, true);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.MEMBER_DELETE, event, UserDelEvent.class);

            processBatch(message);

            verify(performanceUpdateService).closePerformancesByMember(42L);
            verify(redisUserInfoService).logOutAllDevices(42L);
            verify(platformPartnerClientService).markPartnerWithdrawn(42L);
            verify(inboxEventRepository).markDone(message.eventId());
        }

        @Test
        @DisplayName("MEMBER_UPDATE 이벤트는 processMemberEvent의 UPDATE 분기를 그대로 태운다")
        void memberUpdate_callsProcessMemberEvent() {
            MemberUpdateEvent event = new MemberUpdateEvent(10L);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.MEMBER_UPDATE, event, MemberUpdateEvent.class);

            processBatch(message);

            verify(redisUserInfoService).evictMemberInfo(10L);
        }

        @Test
        @DisplayName("MEMBER_REJECTED_MAIL 이벤트는 이메일 알림 수신이 켜져있으면 반려 안내 메일을 발송한다")
        void memberRejectedMail_emailNotificationEnabled_sendsRejectMail() {
            MemberRejectedMailEvent event = new MemberRejectedMailEvent("ref@test.com", "연관회원", "서류 미비", true);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.MEMBER_REJECTED_MAIL, event, MemberRejectedMailEvent.class);

            processBatch(message);

            verify(mailService).sendMemberRejectMail("ref@test.com",
                    new MemberRejectMailData("연관회원", "서류 미비"));
        }

        @Test
        @DisplayName("MEMBER_REJECTED_MAIL 이벤트는 이메일 알림 수신을 꺼뒀으면 반려 안내 메일을 보내지 않는다")
        void memberRejectedMail_emailNotificationDisabled_skipsMail() {
            MemberRejectedMailEvent event = new MemberRejectedMailEvent("ref@test.com", "연관회원", "서류 미비", false);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.MEMBER_REJECTED_MAIL, event, MemberRejectedMailEvent.class);

            processBatch(message);

            verify(mailService, never()).sendMemberRejectMail(any(), any());
        }

        @Test
        @DisplayName("TICKET_MAIL 이벤트는 새로 추가된 메일 상세 필드까지 TicketMailData로 그대로 옮겨 예매 메일을 보낸다")
        void ticketMail_mapsAllDetailFieldsToMailData() {
            LocalDateTime showAt = LocalDateTime.of(2026, 12, 25, 19, 30);
            LocalDateTime cancelledAt = LocalDateTime.of(2026, 12, 2, 9, 15);
            TicketMailEvent event = new TicketMailEvent(EmailType.TICKET_CANCEL, "buyer@test.com", "관객",
                    "테스트 공연", showAt, 8_400L, "payment-key-1", "예매자", "테스트 극장", 3L,
                    "조기예매", "카드", cancelledAt, 12_000L, 1_500L, 10_500L);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.TICKET_MAIL, event, TicketMailEvent.class);

            processBatch(message);

            verify(mailService).sendTicketMail(EmailType.TICKET_CANCEL, "buyer@test.com", new TicketMailData(
                    "관객", "테스트 공연", showAt, 8_400L, "payment-key-1", "예매자", "테스트 극장", 3L,
                    "조기예매", "카드", cancelledAt, 12_000L, 1_500L, 10_500L));
        }

        @Test
        @DisplayName("URGENT_NOTICE_CACHE_EVICT 이벤트는 긴급 공지 캐시를 비운다")
        void urgentNoticeCacheEvict_evictsUrgentNotice() {
            OutboxCdcMessage message = beginProcessingWithoutPayload(OutboxEventType.URGENT_NOTICE_CACHE_EVICT);

            processBatch(message);

            verify(noticeRedisService).evictUrgentNotice();
        }

        @Test
        @DisplayName("PERFORMANCE_AUTOCOMPLETE_SYNC 이벤트는 공연 id로 자동완성 동기화를 호출한다")
        void performanceAutoCompleteSync_callsSyncWithPerformanceId() {
            OutboxCdcMessage message = beginProcessing(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
                    new PerformanceAutoCompleteSyncEvent(7L), PerformanceAutoCompleteSyncEvent.class);

            processBatch(message);

            verify(performanceAutoCompleteSyncService).sync(7L);
        }

        @Test
        @DisplayName("PLATFORM_PARTNER_REGISTER 이벤트는 businessAuthService.processRegistration을 호출한다")
        void platformPartnerRegister_callsProcessRegistration() {
            PlatformPartnerRegistrationEvent event = new PlatformPartnerRegistrationEvent(10L, 42L, "여공 컴퍼니");
            OutboxCdcMessage message = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, event, PlatformPartnerRegistrationEvent.class);

            processBatch(message);

            verify(businessAuthService).processRegistration(10L, 42L, "여공 컴퍼니");
            verify(businessAuthService, never()).processUpdate(any(), any(), any());
        }

        @Test
        @DisplayName("PLATFORM_PARTNER_UPDATE 이벤트는 businessAuthService.processUpdate를 호출한다")
        void platformPartnerUpdate_callsProcessUpdate() {
            PlatformPartnerRegistrationEvent event = new PlatformPartnerRegistrationEvent(10L, 42L, "여공 컴퍼니");
            OutboxCdcMessage message = beginProcessing(OutboxEventType.PLATFORM_PARTNER_UPDATE, event, PlatformPartnerRegistrationEvent.class);

            processBatch(message);

            verify(businessAuthService).processUpdate(10L, 42L, "여공 컴퍼니");
            verify(businessAuthService, never()).processRegistration(any(), any(), any());
        }

        @Test
        @DisplayName("PLATFORM_PARTNER_CONTACT_SYNC 이벤트는 businessAuthService.resyncPartnerContactInfo를 호출한다")
        void platformPartnerContactSync_callsResyncPartnerContactInfo() {
            BusinessAuthPartnerContactSyncEvent event = new BusinessAuthPartnerContactSyncEvent(42L);
            OutboxCdcMessage message = beginProcessing(
                    OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC, event, BusinessAuthPartnerContactSyncEvent.class);

            processBatch(message);

            verify(businessAuthService).resyncPartnerContactInfo(42L);
        }

        @Test
        @DisplayName("INQUIRY_CREATED_SLACK 이벤트는 이벤트 필드로 SlackMsgDto를 조립해 발송한다")
        void inquiryCreatedSlack_buildsAndSendsSlackMessage() {
            InquiryCreatedSlackEvent event = new InquiryCreatedSlackEvent(
                    10L, InquiryType.PERFORMANCE_CHECK, "제목", "홍길동", "hong@test.com", 99L,
                    LocalDateTime.of(2026, 1, 1, 0, 0));
            OutboxCdcMessage message = beginProcessing(OutboxEventType.INQUIRY_CREATED_SLACK, event, InquiryCreatedSlackEvent.class);

            processBatch(message);

            ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
            verify(slackService).createSlackMessage(captor.capture());
            assertThat(captor.getValue().getSubject()).contains("[문의 접수]", "PERFORMANCE_CHECK");
            assertThat(captor.getValue().getContent()).contains("99", "홍길동", "hong@test.com");
        }

        @Test
        @DisplayName("INQUIRY_CREATED_SLACK 이벤트에 refId가 없으면 content에 '연관 ID'가 포함되지 않는다")
        void inquiryCreatedSlack_noRefId_omitsRefIdInContent() {
            InquiryCreatedSlackEvent event = new InquiryCreatedSlackEvent(
                    10L, InquiryType.GENERAL, "제목", "홍길동", "hong@test.com", null,
                    LocalDateTime.of(2026, 1, 1, 0, 0));
            OutboxCdcMessage message = beginProcessing(OutboxEventType.INQUIRY_CREATED_SLACK, event, InquiryCreatedSlackEvent.class);

            processBatch(message);

            ArgumentCaptor<SlackMsgDto> captor = ArgumentCaptor.forClass(SlackMsgDto.class);
            verify(slackService).createSlackMessage(captor.capture());
            assertThat(captor.getValue().getContent()).doesNotContain("연관 ID");
        }

        @Test
        @DisplayName("MAINTENANCE_REDIS_EVICT 이벤트는 해당 targetOs의 점검 로컬 캐시를 비운다")
        void maintenanceRedisEvict_evictsGivenTargetOs() {
            MaintenanceRedisEvictEvent event = new MaintenanceRedisEvictEvent(DeviceType.IOS);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.MAINTENANCE_REDIS_EVICT, event, MaintenanceRedisEvictEvent.class);

            processBatch(message);

            verify(maintenanceCacheService).invalidate(DeviceType.IOS);
        }

        @Test
        @DisplayName("PERFORMANCE_DETAIL_CACHE_EVICT 이벤트는 해당 공연의 L1 캐시를 무효화한다")
        void performanceDetailCacheEvict_invalidatesGivenPerformance() {
            PerformanceDetailCacheEvictEvent event = new PerformanceDetailCacheEvictEvent(77L);
            OutboxCdcMessage message = beginProcessing(
                    OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT, event, PerformanceDetailCacheEvictEvent.class);

            processBatch(message);

            verify(performanceDetailCacheService).invalidate(77L);
            verify(inboxEventRepository).markDone(message.eventId());
        }

        @Test
        @DisplayName("TICKET_NOTIFICATION은 이벤트(수신자 한 명)마다 알림 기록 id를 붙여 보내고 DONE을 남긴다")
        void ticketNotification_sendsEachEvent() {
            AlarmNotificationEvent e1 = new AlarmNotificationEvent(1L, "공연 구매 완료", "1,000원이 결제되었습니다", AlarmSourceType.ORDER, 11L);
            AlarmNotificationEvent e2 = new AlarmNotificationEvent(2L, "공연 결제 실패", "결제된 금액이 없습니다", AlarmSourceType.ORDER, 12L);
            OutboxCdcMessage m1 = beginAlarmProcessing(OutboxEventType.TICKET_NOTIFICATION, e1, 101L);
            OutboxCdcMessage m2 = beginAlarmProcessing(OutboxEventType.TICKET_NOTIFICATION, e2, 102L);

            ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(m1, m2));

            verify(fcmNotificationSender).sendAlarm(e1, 101L);
            verify(fcmNotificationSender).sendAlarm(e2, 102L);
            verify(inboxEventRepository).markDone(m1.eventId());
            verify(inboxEventRepository).markDone(m2.eventId());
        }

        @Test
        @DisplayName("PERFORMANCE_NOTICE_NOTIFICATION은 공지 알림을 보내고 DONE을 남긴다")
        void performanceNotice_sends() {
            AlarmNotificationEvent notice = new AlarmNotificationEvent(1L, "[공연] 새 공지", "공지", AlarmSourceType.PERFORMANCE_NOTICE, 100L);
            OutboxCdcMessage message = beginAlarmProcessing(OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION, notice, 103L);

            processBatch(message);

            verify(fcmNotificationSender).sendAlarm(notice, 103L);
            verify(inboxEventRepository).markDone(message.eventId());
        }

        @Test
        @DisplayName("메일 알림이 실패하면 FAILED만 남기고 예외를 던지지 않는다 — 그 자리 재시도·DLQ 없이 한 번만 시도한다")
        void notification_failure_marksFailedWithoutRetry() {
            MemberRejectedMailEvent event = new MemberRejectedMailEvent("b@test.com", "나", "사유", true);
            OutboxCdcMessage message = beginProcessing(OutboxEventType.MEMBER_REJECTED_MAIL, event, MemberRejectedMailEvent.class);
            org.mockito.Mockito.doThrow(new RuntimeException("메일 전송 실패"))
                    .when(mailService).sendMemberRejectMail(any(), any());

            assertThatCode(() -> processBatch(message)).doesNotThrowAnyException();

            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(message.eventId());
        }

        @Test
        @DisplayName("USER_LOG 이벤트는 userLogJdbcRepository.bulkInsert로 적재된다")
        void userLog_bulkInsertsViaJdbcRepository() {
            UserLog event = UserLog.builder().build();
            OutboxCdcMessage message = beginProcessing(OutboxEventType.USER_LOG, event, UserLog.class);

            processBatch(message);

            verify(userLogJdbcRepository).bulkInsert(List.of(event));
        }

        @Test
        @DisplayName("USER_LOG_BATCH 이벤트는 payload의 로그 목록을 펼쳐 한 번에 bulkInsert한다")
        void userLogBatch_flattensAndBulkInserts() {
            UserLog first = UserLog.builder().refId(1L).build();
            UserLog second = UserLog.builder().refId(2L).build();
            OutboxCdcMessage message = beginProcessing(OutboxEventType.USER_LOG_BATCH,
                    new UserLog[]{first, second}, UserLog[].class);

            processBatch(message);

            verify(userLogJdbcRepository).bulkInsert(List.of(first, second));
        }

        @Test
        @DisplayName("USER_LOG_BATCH는 bulkInsert와 DONE 표시를 한 트랜잭션에서 하고 커밋한다")
        void userLogBatch_insertsAndMarksDoneInOneTransaction() {
            org.springframework.transaction.TransactionStatus tx = org.mockito.Mockito.mock(org.springframework.transaction.TransactionStatus.class);
            when(transactionManager.getTransaction(any())).thenReturn(tx);
            UserLog log = UserLog.builder().refId(1L).build();
            OutboxCdcMessage message = beginProcessing(OutboxEventType.USER_LOG_BATCH, new UserLog[]{log}, UserLog[].class);

            processBatch(message);

            org.mockito.InOrder order = org.mockito.Mockito.inOrder(transactionManager, userLogJdbcRepository, inboxEventRepository);
            order.verify(transactionManager).getTransaction(any());
            order.verify(userLogJdbcRepository).bulkInsert(List.of(log));
            order.verify(inboxEventRepository).markDone(message.eventId());
            order.verify(transactionManager).commit(tx);
        }

        @Test
        @DisplayName("USER_LOG_BATCH의 DONE 표시가 실패하면 삽입까지 롤백하고 FAILED로 남긴다 — 재시도 때 로그가 중복 적재되지 않는다")
        void userLogBatch_markDoneFails_rollsBackInsertAndMarksFailed() {
            org.springframework.transaction.TransactionStatus tx = org.mockito.Mockito.mock(org.springframework.transaction.TransactionStatus.class);
            when(transactionManager.getTransaction(any())).thenReturn(tx);
            UserLog log = UserLog.builder().refId(1L).build();
            OutboxCdcMessage message = beginProcessing(OutboxEventType.USER_LOG_BATCH, new UserLog[]{log}, UserLog[].class);
            org.mockito.Mockito.doThrow(new RuntimeException("DB 연결 끊김")).when(inboxEventRepository).markDone(message.eventId());

            assertThatThrownBy(() -> processBatch(message)).hasMessageContaining("DB 연결 끊김");

            verify(userLogJdbcRepository).bulkInsert(List.of(log));
            verify(transactionManager).rollback(tx);
            verify(transactionManager, never()).commit(any());
            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
        }

        @Test
        @DisplayName("R2_OBJECT_UPLOAD 이벤트는 s3Service.confirmUploads로 키를 넘긴다")
        void r2ObjectUpload_confirmsUploadsViaS3Service() {
            R2ObjectUploadEvent event = new R2ObjectUploadEvent("img/key.jpg", "evt-1");
            OutboxCdcMessage message = beginProcessing(OutboxEventType.R2_OBJECT_UPLOAD, event, R2ObjectUploadEvent.class);

            processBatch(message);

            verify(s3Service).confirmUploads(List.of("img/key.jpg"));
        }

        @Test
        @DisplayName("처리 중 예외가 나면 그 이벤트를 markFailed로 남기고 markDone은 호출하지 않으며, 예외를 그대로 전파한다")
        void processingFails_marksAllFailedAndPropagates() {
            PlatformPartnerRegistrationEvent event = new PlatformPartnerRegistrationEvent(1L, 42L, "연관회원");
            OutboxCdcMessage message = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, event, PlatformPartnerRegistrationEvent.class);
            org.mockito.Mockito.doThrow(new RuntimeException("이니시스 호출 실패"))
                    .when(businessAuthService).processRegistration(any(), any(), any());

            assertThatThrownBy(() -> processBatch(message))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("이니시스 호출 실패");

            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(message.eventId());
        }

        @Test
        @DisplayName("외부 API 호출 타입(이니시스)은 이벤트마다 따로 완료 표시한다 — 2번째가 실패해도 1·3번째는 DONE, 2번째만 FAILED")
        void perEventType_marksEachEventSeparately() {
            PlatformPartnerRegistrationEvent ok1 = new PlatformPartnerRegistrationEvent(1L, 42L, "가");
            PlatformPartnerRegistrationEvent bad = new PlatformPartnerRegistrationEvent(2L, 42L, "나");
            PlatformPartnerRegistrationEvent ok2 = new PlatformPartnerRegistrationEvent(3L, 42L, "다");
            OutboxCdcMessage m1 = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, ok1, PlatformPartnerRegistrationEvent.class);
            OutboxCdcMessage m2 = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, bad, PlatformPartnerRegistrationEvent.class);
            OutboxCdcMessage m3 = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, ok2, PlatformPartnerRegistrationEvent.class);
            // 다른 수신자 호출은 스텁 없이 지나가야 하므로 엄격 스텁 검사에서 뺀다.
            org.mockito.Mockito.lenient().doThrow(new RuntimeException("이니시스 호출 실패"))
                    .when(businessAuthService).processRegistration(eq(2L), any(), any());

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(m1, m2, m3)))
                    .hasMessageContaining("이니시스 호출 실패");

            verify(inboxEventRepository).markDone(m1.eventId());
            verify(inboxEventRepository).markDone(m3.eventId());
            verify(inboxEventRepository).markFailed(eq(m2.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(m2.eventId());
            verify(inboxEventRepository, never()).markFailed(eq(m1.eventId()), anyString());
        }

        @Test
        @DisplayName("외부 API 호출이 아닌 타입(캐시 무효화 등)은 묶음으로 처리해, 하나가 실패하면 묶음 전원을 FAILED로 남긴다")
        void batchType_failure_marksAllFailed() {
            OutboxCdcMessage m1 = beginProcessingWithoutPayload(OutboxEventType.URGENT_NOTICE_CACHE_EVICT);
            OutboxCdcMessage m2 = beginProcessingWithoutPayload(OutboxEventType.URGENT_NOTICE_CACHE_EVICT);
            org.mockito.Mockito.doNothing().doThrow(new RuntimeException("Redis 오류"))
                    .when(noticeRedisService).evictUrgentNotice();

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(m1, m2)))
                    .hasMessageContaining("Redis 오류");

            verify(inboxEventRepository).markFailed(eq(m1.eventId()), anyString());
            verify(inboxEventRepository).markFailed(eq(m2.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(any());
        }

        @Test
        @DisplayName("처리권을 잡는 도중 DB 오류가 나면, 이미 잡은 이벤트를 FAILED로 돌려놓고 예외를 전파한다")
        void beginFails_releasesAlreadyAcquired() {
            OutboxCdcMessage acquired = beginProcessingWithoutPayload(OutboxEventType.URGENT_NOTICE_CACHE_EVICT);
            OutboxCdcMessage broken = buildMessage(OutboxEventType.URGENT_NOTICE_CACHE_EVICT, "{}");
            when(inboxEventRepository.tryBeginProcessing(
                    broken.eventId(), broken.eventType(), broken.payload(), broken.occurredAt()))
                    .thenThrow(new RuntimeException("DB 오류"));

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(acquired, broken)))
                    .hasMessageContaining("DB 오류");

            verify(inboxEventRepository).markFailed(eq(acquired.eventId()), anyString());
            verify(noticeRedisService, never()).evictUrgentNotice();
        }

        @Test
        @DisplayName("처리 실패 뒤 FAILED 기록이 한 번 실패해도, 배치 마무리에서 다시 FAILED로 돌린다")
        void markFailedFails_retriedOnRelease() {
            PlatformPartnerRegistrationEvent event = new PlatformPartnerRegistrationEvent(2L, 42L, "나");
            OutboxCdcMessage message = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, event, PlatformPartnerRegistrationEvent.class);
            org.mockito.Mockito.doThrow(new RuntimeException("이니시스 호출 실패"))
                    .when(businessAuthService).processRegistration(any(), any(), any());
            org.mockito.Mockito.doThrow(new RuntimeException("DB 오류")).doNothing()
                    .when(inboxEventRepository).markFailed(eq(message.eventId()), anyString());

            assertThatThrownBy(() -> processBatch(message))
                    .hasMessageContaining("이니시스 호출 실패");

            verify(inboxEventRepository, org.mockito.Mockito.times(2)).markFailed(eq(message.eventId()), anyString());
        }

        @Test
        @DisplayName("이미 DONE으로 끝낸 이벤트는 같은 배치의 다른 실패가 있어도 FAILED로 돌리지 않는다")
        void settledEvents_notReleased() {
            OutboxCdcMessage done = beginProcessingWithoutPayload(OutboxEventType.URGENT_NOTICE_CACHE_EVICT);
            PlatformPartnerRegistrationEvent event = new PlatformPartnerRegistrationEvent(2L, 42L, "나");
            OutboxCdcMessage failing = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, event, PlatformPartnerRegistrationEvent.class);
            org.mockito.Mockito.doThrow(new RuntimeException("이니시스 호출 실패"))
                    .when(businessAuthService).processRegistration(any(), any(), any());

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(done, failing)))
                    .hasMessageContaining("이니시스 호출 실패");

            verify(inboxEventRepository).markDone(done.eventId());
            verify(inboxEventRepository, never()).markFailed(eq(done.eventId()), anyString());
        }

        @Test
        @DisplayName("옛 단일 큐의 섞인 배치에서 한 타입이 실패해도 다른 타입은 끝까지 처리한다")
        void mixedBatch_oneTypeFails_otherTypeStillProcessed() {
            PlatformPartnerRegistrationEvent bad = new PlatformPartnerRegistrationEvent(2L, 42L, "나");
            OutboxCdcMessage failing = beginProcessing(OutboxEventType.PLATFORM_PARTNER_REGISTER, bad, PlatformPartnerRegistrationEvent.class);
            OutboxCdcMessage other = beginProcessingWithoutPayload(OutboxEventType.URGENT_NOTICE_CACHE_EVICT);
            org.mockito.Mockito.doThrow(new RuntimeException("이니시스 호출 실패"))
                    .when(businessAuthService).processRegistration(any(), any(), any());

            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(failing, other)))
                    .hasMessageContaining("이니시스 호출 실패");

            verify(noticeRedisService).evictUrgentNotice();
            verify(inboxEventRepository).markDone(other.eventId());
        }

        private OutboxCdcMessage buildMessage(OutboxEventType type, String payload) {
            return new OutboxCdcMessage(UUID.randomUUID(), type, payload, LocalDateTime.now());
        }

        /**
         * tryBeginProcessing=true로 스텁하고, payload 역직렬화 결과로 주어진 event를 반환하도록 세팅한다.
         * payload 문자열에 매 호출마다 고유한 UUID를 심는다 — 고정 리터럴을 쓰면 같은 배치 안에서
         * 같은 eventClass로 이 메서드를 두 번 호출할 때(예: TICKET_NOTIFICATION 2건 배치 테스트)
         * objectMapper.readValue(payload, eventClass) 스텁이 (같은 payload, 같은 class) 인자로
         * 겹쳐서 뒤에 stub한 event가 앞선 stub을 덮어써 버린다.
         */
        // 페이로드를 읽지 않는 타입(캐시 키가 하나뿐인 무효화/재동기화) 전용 — payload 역직렬화 스텁을 두지 않는다.
        private OutboxCdcMessage beginProcessingWithoutPayload(OutboxEventType type) {
            OutboxCdcMessage message = buildMessage(type, "{}");
            when(inboxEventRepository.tryBeginProcessing(
                    message.eventId(), message.eventType(), message.payload(), message.occurredAt()))
                    .thenReturn(true);
            return message;
        }

        private <T> OutboxCdcMessage beginProcessing(OutboxEventType type, T event, Class<T> eventClass) {
            OutboxCdcMessage message = buildMessage(type, "{\"raw\":\"" + UUID.randomUUID() + "\"}");
            when(inboxEventRepository.tryBeginProcessing(
                    message.eventId(), message.eventType(), message.payload(), message.occurredAt()))
                    .thenReturn(true);
            try {
                when(objectMapper.readValue(message.payload(), eventClass)).thenReturn(event);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            return message;
        }

        // 알림 타입 전용 — 처리권과 알림 기록을 함께 잡는 경로(tryBeginAlarmProcessing)와 알림 기록 id(= inbox id) 조회를 스텁한다.
        private OutboxCdcMessage beginAlarmProcessing(OutboxEventType type, AlarmNotificationEvent event, Long alarmId) {
            OutboxCdcMessage message = buildMessage(type, "{\"raw\":\"" + UUID.randomUUID() + "\"}");
            when(inboxEventRepository.tryBeginAlarmProcessing(
                    message.eventId(), message.eventType(), message.payload(), message.occurredAt(), event))
                    .thenReturn(true);
            when(inboxEventRepository.findIdByEventId(message.eventId())).thenReturn(java.util.Optional.of(alarmId));
            try {
                when(objectMapper.readValue(message.payload(), AlarmNotificationEvent.class)).thenReturn(event);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            return message;
        }

        private void processBatch(OutboxCdcMessage message) {
            ReflectionTestUtils.invokeMethod(rabbitMqManager, "processOutboxBatch", List.of(message));
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  retryOutboxEvent — 관리자 수동 재실행(InboxEventService) 전용 진입점
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("retryOutboxEvent — 관리자 수동 재실행")
    class RetryOutboxEventTests {

        @Test
        @DisplayName("재실행 처리권을 잡으면 tryBeginProcessing 없이 바로 처리하고 markDone한다")
        void success_skipsDedupAndMarksDone() throws IOException {
            MaintenanceRedisEvictEvent event = new MaintenanceRedisEvictEvent(DeviceType.WEB);
            OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.MAINTENANCE_REDIS_EVICT,
                    "{\"targetOs\":\"WEB\"}", LocalDateTime.now());
            when(inboxEventRepository.tryAcquireForRetry(message.eventId())).thenReturn(true);
            when(objectMapper.readValue(message.payload(), MaintenanceRedisEvictEvent.class)).thenReturn(event);

            rabbitMqManager.retryOutboxEvent(message);

            verify(maintenanceCacheService).invalidate(DeviceType.WEB);
            verify(inboxEventRepository, never()).tryBeginProcessing(any(), any(), any(), any());
            verify(inboxEventRepository).markDone(message.eventId());
        }

        @Test
        @DisplayName("재실행이 다시 실패하면 새 failure_reason으로 markFailed하고 예외를 그대로 던진다")
        void failure_marksFailedAndRethrows() throws IOException {
            MaintenanceRedisEvictEvent event = new MaintenanceRedisEvictEvent(DeviceType.WEB);
            OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.MAINTENANCE_REDIS_EVICT,
                    "{\"targetOs\":\"WEB\"}", LocalDateTime.now());
            when(inboxEventRepository.tryAcquireForRetry(message.eventId())).thenReturn(true);
            when(objectMapper.readValue(message.payload(), MaintenanceRedisEvictEvent.class)).thenReturn(event);
            org.mockito.Mockito.doThrow(new RuntimeException("Redis 오류"))
                    .when(maintenanceCacheService).invalidate(DeviceType.WEB);

            assertThatThrownBy(() -> rabbitMqManager.retryOutboxEvent(message))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("Redis 오류");

            verify(inboxEventRepository).markFailed(eq(message.eventId()), anyString());
            verify(inboxEventRepository, never()).markDone(any());
        }

        @Test
        @DisplayName("다른 소비자가 처리 중이라 처리권을 못 잡으면 처리하지 않고 거부한다")
        void notAcquired_rejectsWithoutProcessing() {
            OutboxCdcMessage message = new OutboxCdcMessage(UUID.randomUUID(), OutboxEventType.MAINTENANCE_REDIS_EVICT,
                    "{\"targetOs\":\"WEB\"}", LocalDateTime.now());
            when(inboxEventRepository.tryAcquireForRetry(message.eventId())).thenReturn(false);

            assertThatThrownBy(() -> rabbitMqManager.retryOutboxEvent(message))
                    .isInstanceOf(UnsupportedInboxEventRetryException.class);

            verify(maintenanceCacheService, never()).invalidate(any());
            verify(inboxEventRepository, never()).markDone(any());
            verify(inboxEventRepository, never()).markFailed(any(), any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  DLQ 최종 기록
    // ════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("타입별 outbox 큐에서 재시도 소진 후 DLQ에 도달한 메시지는 별도로 기록하지 않는다(이미 FAILED로 남아 있음)")
    void recordFailedMessage_fromOutboxTypeQueue_doesNotRecordAgain() {
        Message message = buildMessage("payload".getBytes(StandardCharsets.UTF_8),
                MqConstants.outboxQueueName(OutboxEventType.TICKET_MAIL), "rejected", 3);

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

        verify(inboxEventRepository, never()).recordDirectFailure(any(), any(), any(), any());
    }

    @Test
    @DisplayName("옛 단일 큐(outboxEventQueue)에서 DLQ에 도달한 메시지도 별도로 기록하지 않는다")
    void recordFailedMessage_fromLegacyOutboxQueue_doesNotRecordAgain() {
        Message message = buildMessage("payload".getBytes(StandardCharsets.UTF_8),
                MqConstants.LEGACY_OUTBOX_EVENT_QUEUE, "rejected", 3);

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

        verify(inboxEventRepository, never()).recordDirectFailure(any(), any(), any(), any());
    }

    @Test
    @DisplayName("x-death 헤더가 없는 메시지(예: FcmNotificationSender의 직접 DLQ 발행)는 새 event_id로 FAILED row를 기록한다")
    void recordFailedMessage_noXDeathHeader_recordsDirectFailure() {
        Message message = new Message("payload".getBytes(StandardCharsets.UTF_8), new MessageProperties());

        ReflectionTestUtils.invokeMethod(rabbitMqManager, "recordFailedMessage", message);

        verify(inboxEventRepository).recordDirectFailure(
                any(UUID.class), eq(OutboxEventType.TICKET_NOTIFICATION), eq("payload"), anyString());
    }

    private Message buildMessage(byte[] body, String originQueue, String reason, int count) {
        MessageProperties properties = new MessageProperties();
        properties.setHeader("x-death", List.of(Map.of(
                "queue", originQueue,
                "reason", reason,
                "count", count)));
        return new Message(body, properties);
    }
}
