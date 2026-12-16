package com.yeogong.demo.notice;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.notice.port.NoticePort;
import com.yeogong.demo.appversion.port.AppVersionPort;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.NoticeUpdatePolicy;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.event.event.MaintenanceRedisEvictEvent;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.notice.dto.NoticeCreateRequest;
import com.yeogong.demo.notice.dto.NoticeResponse;
import com.yeogong.demo.notice.dto.NoticeUpdateRequest;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.policy.RefundPolicy;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.event.event.UrgentNoticeCacheEvictEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NoticeServiceTest {

    @Mock private NoticePort noticePort;
    @Mock private PerformancePort performancePort;
    @Mock private AppVersionPort appVersionPort;
    @Mock private MemberService memberService;
    @Mock private NoticeRedisService noticeRedisService;
    @Mock private OutboxEventPublisher outboxEventPublisher;

    @InjectMocks private NoticeService noticeService;

    private static final Long PERFORMANCE_ID = 1L;
    private static final AppVersion TEST_APP_VERSION = new AppVersion(AppPlatform.IOS, 1, 0, 0, LocalDate.now(), null);

    // saveNotice/updateNotice가 항상 appVersionId를 조회하므로, 이를 쓰지 않는 나머지 테스트(getLatestNotice
    // 등)에서 UnnecessaryStubbingException이 나지 않도록 lenient로 등록한다.
    @BeforeEach
    void stubAppVersionRepository() {
        lenient().when(appVersionPort.findById(any())).thenReturn(Optional.of(TEST_APP_VERSION));
    }

    // ════════════════════════════════════════════════════════════════════
    //  saveNotice
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("saveNotice — 공고 저장")
    class SaveNoticeTests {

        @BeforeEach
        void stubSaveReturnsSameEntity() {
            // saveNotice가 save() 반환값(생성된 Notice)의 type을 보고 Redis 캐시 갱신 여부를 결정하므로,
            // 실제 리포지토리처럼 저장한 엔티티를 그대로 돌려주도록 스텁한다.
            when(noticePort.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        }

        @Test
        @DisplayName("type/title/content가 그대로 Notice에 담겨 저장되고, 등록한 관리자가 작성자로 함께 저장된다")
        void saveNotice_savesNoticeWithCorrectFieldsAndWriter() {
            Member admin = buildMember(MemberType.MASTER);
            when(memberService.securityMemberRead()).thenReturn(admin);
            NoticeCreateRequest request = buildRequest(NoticeType.CANCEL_REFUND_FREE, "제목", "무료 공연 취소 환불 규정");

            noticeService.saveNotice(request);

            verify(noticePort).save(argThat(n ->
                    n.getType() == NoticeType.CANCEL_REFUND_FREE
                    && "제목".equals(n.getTitle())
                    && "무료 공연 취소 환불 규정".equals(n.getContent())
                    && n.getWriter() == admin));
        }

        @Test
        @DisplayName("CANCEL_REFUND_PAID 타입으로 저장된다")
        void saveNotice_cancelRefundPaid_savesCorrectType() {
            NoticeCreateRequest request = buildRequest(NoticeType.CANCEL_REFUND_PAID, "제목", "유료 공연 취소 환불 규정");

            noticeService.saveNotice(request);

            verify(noticePort).save(argThat(n -> n.getType() == NoticeType.CANCEL_REFUND_PAID));
        }

        @Test
        @DisplayName("SETTLEMENT_GUIDE 타입으로 저장된다")
        void saveNotice_settlementGuide_savesCorrectType() {
            NoticeCreateRequest request = buildRequest(NoticeType.SETTLEMENT_GUIDE, "제목", "정산 안내 내용");

            noticeService.saveNotice(request);

            verify(noticePort).save(argThat(n -> n.getType() == NoticeType.SETTLEMENT_GUIDE));
        }

        @Test
        @DisplayName("URGENT 타입은 expireDate/targetPlatforms와 함께 저장되고 Redis 캐시는 무효화된다")
        void saveNotice_urgentType_savesAndPublishesCacheEvict() {
            LocalDateTime expireDate = LocalDateTime.now().plusDays(3);
            NoticeCreateRequest request = buildUrgentRequest("서버 긴급 안내", expireDate, List.of(DeviceType.ALL));

            noticeService.saveNotice(request);

            verify(noticePort).save(argThat(n ->
                    n.getType() == NoticeType.URGENT
                    && expireDate.equals(n.getExpireDate())
                    && n.getTargetPlatforms().equals(List.of(DeviceType.ALL))));
            // 캐시는 이제 "만료 안 된 것 전체" 목록이라 새로 생긴 한 건만으로 재구성할 수 없으므로,
            // 덮어쓰지 않고 무효화해 다음 폴링 요청이 DB에서 전체 목록을 다시 채우게 한다.
            verify(outboxEventPublisher).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any(UrgentNoticeCacheEvictEvent.class));
            verify(noticeRedisService, never()).evictUrgentNotice();
        }

        @Test
        @DisplayName("task.md(공지 관련 추가 지시 5번) — MAINTENANCE 타입은 maintenanceStartDate/targetPlatforms와 함께 저장되고 Redis 캐시는 무효화된다")
        void saveNotice_maintenanceType_savesAndPublishesCacheEvict() {
            LocalDateTime start = LocalDateTime.now();
            LocalDateTime end = start.plusHours(3);
            NoticeCreateRequest request = buildMaintenanceRequest("DB 마이그레이션 점검", start, end, List.of(DeviceType.ANDROID));

            noticeService.saveNotice(request);

            verify(noticePort).save(argThat(n ->
                    n.getType() == NoticeType.MAINTENANCE
                    && start.equals(n.getMaintenanceStartDate())
                    && end.equals(n.getExpireDate())
                    && n.getTargetPlatforms().equals(List.of(DeviceType.ANDROID))));
            verify(outboxEventPublisher).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any(UrgentNoticeCacheEvictEvent.class));
            verify(noticeRedisService, never()).evictUrgentNotice();
            // MaintenanceFilter의 "점검 없음" 표시가 새 점검을 TTL만큼 늦추지 않도록 대상 플랫폼 키도 무효화한다.
            verify(outboxEventPublisher).publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(DeviceType.ANDROID));
        }

        @Test
        @DisplayName("APP_UPDATE 타입은 updatePolicy/targetPlatforms와 함께 저장되고 Redis 캐시는 무효화된다")
        void saveNotice_appUpdateType_savesAndPublishesCacheEvict() {
            LocalDateTime expireDate = LocalDateTime.now().plusDays(1);
            NoticeCreateRequest request = buildAppUpdateRequest(
                    "신규 버전 출시", expireDate, NoticeUpdatePolicy.FORCED, List.of(DeviceType.IOS, DeviceType.ANDROID));

            noticeService.saveNotice(request);

            verify(noticePort).save(argThat(n ->
                    n.getType() == NoticeType.APP_UPDATE
                    && n.getUpdatePolicy() == NoticeUpdatePolicy.FORCED
                    && n.getTargetPlatforms().containsAll(List.of(DeviceType.IOS, DeviceType.ANDROID))));
            verify(outboxEventPublisher).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any(UrgentNoticeCacheEvictEvent.class));
            verify(noticeRedisService, never()).evictUrgentNotice();
        }

        @Test
        @DisplayName("폴링 대상이 아닌 타입(SETTLEMENT_GUIDE 등)은 Redis 캐시를 갱신하지 않는다")
        void saveNotice_nonUrgentType_doesNotTouchRedis() {
            NoticeCreateRequest request = buildRequest(NoticeType.SETTLEMENT_GUIDE, "제목", "정산 안내 내용");

            noticeService.saveNotice(request);

            verifyNoInteractions(noticeRedisService);
        }
    }

    // task.md 2~3번 검증 실패 케이스는 validateTypeSpecificFields가 noticePort.save() 호출
    // 전에 예외를 던지므로, 위 SaveNoticeTests의 save() 스텁을 공유하면 STRICT_STUBS가
    // UnnecessaryStubbingException을 던진다 — 별도 nested class로 분리한다.
    @Nested
    @DisplayName("saveNotice — 타입별 updatePolicy/targetPlatforms/maintenanceStartDate 검증 실패")
    class SaveNoticeValidationTests {

        @Test
        @DisplayName("APP_UPDATE인데 updatePolicy가 없으면 IllegalArgumentException이 발생하고 저장하지 않는다")
        void saveNotice_appUpdateWithoutUpdatePolicy_throws() {
            NoticeCreateRequest request = buildAppUpdateRequest(
                    "신규 버전 출시", LocalDateTime.now().plusDays(1), null, List.of(DeviceType.IOS));

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("updatePolicy");
            verify(noticePort, never()).save(any());
        }

        @Test
        @DisplayName("APP_UPDATE인데 targetPlatforms가 비어있으면 IllegalArgumentException이 발생한다")
        void saveNotice_appUpdateWithoutTargetPlatforms_throws() {
            NoticeCreateRequest request = buildAppUpdateRequest(
                    "신규 버전 출시", LocalDateTime.now().plusDays(1), NoticeUpdatePolicy.RECOMMENDED, List.of());

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("targetPlatforms");
        }

        @Test
        @DisplayName("APP_UPDATE의 targetPlatforms에 ALL이 포함되면 IllegalArgumentException이 발생한다")
        void saveNotice_appUpdateWithAllPlatform_throws() {
            NoticeCreateRequest request = buildAppUpdateRequest(
                    "신규 버전 출시", LocalDateTime.now().plusDays(1), NoticeUpdatePolicy.RECOMMENDED, List.of(DeviceType.ALL));

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("IOS/ANDROID");
        }

        @Test
        @DisplayName("URGENT인데 updatePolicy를 지정하면 IllegalArgumentException이 발생한다")
        void saveNotice_urgentWithUpdatePolicy_throws() {
            NoticeCreateRequest request = buildUrgentRequestWithUpdatePolicy(
                    "서버 긴급 안내", LocalDateTime.now().plusDays(1), NoticeUpdatePolicy.FORCED, List.of(DeviceType.ALL));

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("updatePolicy");
        }

        @Test
        @DisplayName("URGENT인데 targetPlatforms가 비어있으면 IllegalArgumentException이 발생한다")
        void saveNotice_urgentWithoutTargetPlatforms_throws() {
            NoticeCreateRequest request = buildUrgentRequest("서버 긴급 안내", LocalDateTime.now().plusDays(1), List.of());

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("targetPlatforms");
        }

        @Test
        @DisplayName("CANCEL_REFUND_FREE 등 그 외 타입에 targetPlatforms를 지정하면 IllegalArgumentException이 발생한다")
        void saveNotice_nonPollingTypeWithTargetPlatforms_throws() {
            NoticeCreateRequest request = buildRequest(NoticeType.CANCEL_REFUND_FREE, "제목", "무료 공연 취소 환불 규정");
            ReflectionTestUtils.setField(request, "targetPlatforms", List.of(DeviceType.ALL));

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("targetPlatforms");
        }

        @Test
        @DisplayName("MAINTENANCE인데 targetPlatforms가 비어있으면 IllegalArgumentException이 발생한다")
        void saveNotice_maintenanceWithoutTargetPlatforms_throws() {
            NoticeCreateRequest request = buildMaintenanceRequest(
                    "점검 안내", LocalDateTime.now(), LocalDateTime.now().plusHours(1), List.of());

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("targetPlatforms");
        }

        @Test
        @DisplayName("MAINTENANCE인데 maintenanceStartDate가 없으면 IllegalArgumentException이 발생하고 저장하지 않는다")
        void saveNotice_maintenanceWithoutStartDate_throws() {
            NoticeCreateRequest request = buildRequest(NoticeType.MAINTENANCE, "점검 안내", "점검 안내");
            ReflectionTestUtils.setField(request, "expireDate", LocalDateTime.now().plusHours(1));
            ReflectionTestUtils.setField(request, "targetPlatforms", List.of(DeviceType.ALL));

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("maintenanceStartDate");
            verify(noticePort, never()).save(any());
        }

        @Test
        @DisplayName("MAINTENANCE의 점검 시작 일시가 종료(expireDate)보다 늦으면 IllegalArgumentException이 발생한다")
        void saveNotice_maintenanceWithStartAfterExpire_throws() {
            LocalDateTime start = LocalDateTime.now().plusHours(3);
            NoticeCreateRequest request = buildMaintenanceRequest(
                    "점검 안내", start, start.minusHours(1), List.of(DeviceType.ALL));

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("시작 일시는 종료 일시");
        }

        @Test
        @DisplayName("MAINTENANCE가 아닌 타입에 maintenanceStartDate를 지정하면 IllegalArgumentException이 발생한다")
        void saveNotice_nonMaintenanceTypeWithMaintenanceStartDate_throws() {
            NoticeCreateRequest request = buildUrgentRequest("서버 긴급 안내", LocalDateTime.now().plusDays(1), List.of(DeviceType.ALL));
            ReflectionTestUtils.setField(request, "maintenanceStartDate", LocalDateTime.now());

            assertThatThrownBy(() -> noticeService.saveNotice(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("maintenanceStartDate");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  updateNotice / deleteNotice
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("updateNotice — 공고 수정")
    class UpdateNoticeTests {

        @Test
        @DisplayName("기존 행을 그대로 수정한다(새 이력을 추가하지 않음)")
        void updateNotice_mutatesExistingEntity() {
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "기존 제목", "기존 내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildUpdateRequest(NoticeType.CANCEL_REFUND_FREE, "새 제목", "새 내용",
                    LocalDateTime.now().plusYears(1), null, null, null);

            noticeService.updateNotice(1L, request);

            assertThat(notice.getTitle()).isEqualTo("새 제목");
            assertThat(notice.getContent()).isEqualTo("새 내용");
            verify(noticePort, never()).save(any());
        }

        @Test
        @DisplayName("수정 전/후 타입이 모두 폴링 대상이 아니면 Redis 캐시를 건드리지 않는다")
        void updateNotice_nonPollingTypes_doesNotTouchRedis() {
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "기존 제목", "기존 내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildUpdateRequest(NoticeType.CANCEL_REFUND_PAID, "새 제목", "새 내용",
                    LocalDateTime.now().plusYears(1), null, null, null);

            noticeService.updateNotice(1L, request);

            verify(noticeRedisService, never()).evictUrgentNotice();
            verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any());
        }

        @Test
        @DisplayName("수정 후 타입이 폴링 대상(URGENT)이면 Redis 캐시를 비운다")
        void updateNotice_becomesPollingType_publishesCacheEvict() {
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "기존 제목", "기존 내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildUpdateRequest(
                    NoticeType.URGENT, "새 제목", "새 내용", LocalDateTime.now().plusHours(1), null, null, List.of(DeviceType.ALL));

            noticeService.updateNotice(1L, request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any(UrgentNoticeCacheEvictEvent.class));
            verify(noticeRedisService, never()).evictUrgentNotice();
        }

        @Test
        @DisplayName("수정 전 타입이 폴링 대상이었다가 아닌 타입으로 바뀌어도 Redis 캐시를 비운다(낡은 캐시 방지)")
        void updateNotice_wasPollingType_publishesCacheEvictEvenIfNoLongerPolling() {
            Notice notice = new Notice(null, NoticeType.URGENT, "기존 제목", "기존 내용",
                    LocalDateTime.now().plusHours(1), null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildUpdateRequest(NoticeType.SETTLEMENT_GUIDE, "새 제목", "새 내용",
                    LocalDateTime.now().plusYears(1), null, null, null);

            noticeService.updateNotice(1L, request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any(UrgentNoticeCacheEvictEvent.class));
            verify(noticeRedisService, never()).evictUrgentNotice();
        }

        @Test
        @DisplayName("존재하지 않는 공고를 수정하려 하면 RuntimeException이 발생한다")
        void updateNotice_notFound_throws() {
            when(noticePort.findById(999L)).thenReturn(Optional.empty());
            NoticeUpdateRequest request = buildUpdateRequest(NoticeType.SETTLEMENT_GUIDE, "제목", "내용",
                    LocalDateTime.now().plusYears(1), null, null, null);

            assertThatThrownBy(() -> noticeService.updateNotice(999L, request))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("존재하지 않는 공고");
        }

        @Test
        @DisplayName("task.md 추가 지시 5·10번 — MAINTENANCE 타입을 그대로 수정하면 기존 targetPlatforms에 대해 캐시 무효화 이벤트를 발행한다")
        void updateNotice_maintenanceType_publishesEvictEventForTargetPlatforms() {
            Notice notice = new Notice(null, NoticeType.MAINTENANCE, "점검 안내", "점검 안내",
                    LocalDateTime.now().plusHours(1), LocalDateTime.now(), null, List.of(DeviceType.IOS), MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildMaintenanceUpdateRequest(
                    "점검 안내(수정)", LocalDateTime.now(), LocalDateTime.now().plusHours(2), List.of(DeviceType.IOS));

            noticeService.updateNotice(1L, request);

            verify(outboxEventPublisher).publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(DeviceType.IOS));
        }

        @Test
        @DisplayName("MAINTENANCE 타입에서 targetPlatforms가 바뀌면 이전/이후 값 둘 다 캐시 무효화 이벤트를 발행한다")
        void updateNotice_maintenanceTargetPlatformsChanged_evictsBothOldAndNew() {
            Notice notice = new Notice(null, NoticeType.MAINTENANCE, "점검 안내", "점검 안내",
                    LocalDateTime.now().plusHours(1), LocalDateTime.now(), null, List.of(DeviceType.IOS), MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildMaintenanceUpdateRequest(
                    "점검 안내(수정)", LocalDateTime.now(), LocalDateTime.now().plusHours(2), List.of(DeviceType.ANDROID));

            noticeService.updateNotice(1L, request);

            verify(outboxEventPublisher).publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(DeviceType.IOS));
            verify(outboxEventPublisher).publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(DeviceType.ANDROID));
        }

        @Test
        @DisplayName("MAINTENANCE가 아닌 타입을 수정하면 MaintenanceRedisEvictEvent를 발행하지 않는다")
        void updateNotice_nonMaintenanceType_doesNotPublishMaintenanceEvent() {
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "제목", "내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));
            NoticeUpdateRequest request = buildUpdateRequest(NoticeType.CANCEL_REFUND_PAID, "제목", "내용",
                    LocalDateTime.now().plusYears(1), null, null, null);

            noticeService.updateNotice(1L, request);

            verify(outboxEventPublisher, never()).publish(any(), any());
        }
    }

    @Nested
    @DisplayName("deleteNotice — 공고 삭제")
    class DeleteNoticeTests {

        @Test
        @DisplayName("공고를 하드 삭제한다")
        void deleteNotice_deletesEntity() {
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "제목", "내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));

            noticeService.deleteNotice(1L);

            verify(noticePort).delete(notice);
        }

        @Test
        @DisplayName("폴링 대상 타입 공고를 삭제하면 Redis 캐시를 비운다")
        void deleteNotice_pollingType_publishesCacheEvict() {
            Notice notice = new Notice(null, NoticeType.URGENT, "제목", "내용",
                    LocalDateTime.now().plusHours(1), null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));

            noticeService.deleteNotice(1L);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any(UrgentNoticeCacheEvictEvent.class));
            verify(noticeRedisService, never()).evictUrgentNotice();
        }

        @Test
        @DisplayName("폴링 대상이 아닌 타입 공고를 삭제하면 Redis 캐시를 건드리지 않는다")
        void deleteNotice_nonPollingType_doesNotTouchRedis() {
            Notice notice = new Notice(null, NoticeType.SETTLEMENT_GUIDE, "제목", "내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));

            noticeService.deleteNotice(1L);

            verify(noticeRedisService, never()).evictUrgentNotice();
            verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.URGENT_NOTICE_CACHE_EVICT), any());
        }

        @Test
        @DisplayName("task.md 추가 지시 5·10번 — MAINTENANCE 타입 공고를 삭제하면 targetPlatforms 전부에 대해 MaintenanceRedisEvictEvent를 발행한다")
        void deleteNotice_maintenanceType_publishesEvictEventForEachTargetPlatform() {
            Notice notice = new Notice(null, NoticeType.MAINTENANCE, "점검 안내", "점검 안내",
                    LocalDateTime.now().plusHours(1), LocalDateTime.now(), null, List.of(DeviceType.IOS, DeviceType.ANDROID), MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));

            noticeService.deleteNotice(1L);

            verify(outboxEventPublisher).publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(DeviceType.IOS));
            verify(outboxEventPublisher).publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(DeviceType.ANDROID));
        }

        @Test
        @DisplayName("MAINTENANCE가 아닌 타입을 삭제하면 MaintenanceRedisEvictEvent를 발행하지 않는다")
        void deleteNotice_nonMaintenanceType_doesNotPublishEvent() {
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "제목", "내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findById(1L)).thenReturn(Optional.of(notice));

            noticeService.deleteNotice(1L);

            verify(outboxEventPublisher, never()).publish(any(), any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getActiveUrgentNotices — 긴급 공지 폴링 조회 (사용자 요청으로 "최신 1건" → "만료 안 된 전체")
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getActiveUrgentNotices — 긴급 공지 폴링 조회")
    class GetActiveUrgentNoticesTests {

        @Test
        @DisplayName("Redis 캐시에 있으면 그대로 반환하고 DB는 조회하지 않는다")
        void getActiveUrgentNotices_cacheHit_returnsFromRedisWithoutTouchingDb() {
            NoticeResponse cached = NoticeResponse.of(
                    1L, NoticeType.URGENT, "긴급 공지", "서버 장애 안내", LocalDateTime.now(), LocalDateTime.now().plusHours(1),
                    null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, AppVersionResponse.from(TEST_APP_VERSION));
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.of(List.of(cached)));

            List<NoticeResponse> result = noticeService.getActiveUrgentNotices();

            assertThat(result).containsExactly(cached);
            verify(noticePort, never())
                    .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(any(), any());
        }

        @Test
        @DisplayName("Redis 캐시 미스 시 DB에서 만료 안 된 것 전부를 조회하고, 그 결과로 캐시를 다시 채운다(write-back, 이미 존재하면 덮어쓰지 않음)")
        void getActiveUrgentNotices_cacheMiss_fallsBackToDbAndWritesBackIfAbsent() {
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.empty());
            Notice urgent = new Notice(null, NoticeType.URGENT, "긴급 공지", "서버 장애 안내",
                    LocalDateTime.now().plusHours(1), null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, TEST_APP_VERSION);
            Notice maintenance = new Notice(null, NoticeType.MAINTENANCE, "점검 안내", "점검 예정",
                    LocalDateTime.now().plusHours(2), LocalDateTime.now(), null, List.of(DeviceType.ALL), MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findByTypeInAndExpireDateAfterOrderByCreateDateDesc(
                    eq(List.of(NoticeType.APP_UPDATE, NoticeType.URGENT, NoticeType.MAINTENANCE)), any(LocalDateTime.class)))
                    .thenReturn(List.of(urgent, maintenance));

            List<NoticeResponse> result = noticeService.getActiveUrgentNotices();

            assertThat(result).hasSize(2);
            assertThat(result).extracting(NoticeResponse::getType)
                    .containsExactly(NoticeType.URGENT, NoticeType.MAINTENANCE);
            verify(noticeRedisService).saveUrgentNoticesIfAbsent(result);
        }

        @Test
        @DisplayName("캐시 미스 + 해당하는 공고가 DB에도 없으면 빈 리스트를 반환하고, 빈 리스트로 write-back한다")
        void getActiveUrgentNotices_noNotice_returnsEmptyListAndWritesBackEmpty() {
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.empty());
            when(noticePort.findByTypeInAndExpireDateAfterOrderByCreateDateDesc(any(), any(LocalDateTime.class)))
                    .thenReturn(List.of());

            List<NoticeResponse> result = noticeService.getActiveUrgentNotices();

            assertThat(result).isEmpty();
            verify(noticeRedisService).saveUrgentNoticesIfAbsent(List.of());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getActiveUrgentNotices(DeviceType) — 사용자 요청: UA로 판별한 플랫폼 기준으로 필터링
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getActiveUrgentNotices(platform) — 요청 플랫폼 기준 필터링")
    class GetActiveUrgentNoticesFilteredByPlatformTests {

        @Test
        @DisplayName("targetPlatforms에 요청 플랫폼이 포함된 공고만 반환한다")
        void returnsOnlyNoticesTargetingRequestPlatform() {
            NoticeResponse iosOnly = NoticeResponse.of(
                    1L, NoticeType.APP_UPDATE, "iOS 업데이트", "iOS 업데이트 안내", LocalDateTime.now(), LocalDateTime.now().plusDays(1),
                    null, NoticeUpdatePolicy.RECOMMENDED, List.of(DeviceType.IOS), MemberType.AUDIENCE, AppVersionResponse.from(TEST_APP_VERSION));
            NoticeResponse androidOnly = NoticeResponse.of(
                    2L, NoticeType.APP_UPDATE, "Android 업데이트", "Android 업데이트 안내", LocalDateTime.now(), LocalDateTime.now().plusDays(1),
                    null, NoticeUpdatePolicy.RECOMMENDED, List.of(DeviceType.ANDROID), MemberType.AUDIENCE, AppVersionResponse.from(TEST_APP_VERSION));
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.of(List.of(iosOnly, androidOnly)));

            List<NoticeResponse> result = noticeService.getActiveUrgentNotices(DeviceType.IOS);

            assertThat(result).containsExactly(iosOnly);
        }

        @Test
        @DisplayName("targetPlatforms가 ALL인 공고는 어떤 요청 플랫폼에도 포함된다")
        void allTargetedNotices_matchAnyPlatform() {
            NoticeResponse allTargeted = NoticeResponse.of(
                    1L, NoticeType.URGENT, "전체 긴급 공지", "안내", LocalDateTime.now(), LocalDateTime.now().plusHours(1),
                    null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, AppVersionResponse.from(TEST_APP_VERSION));
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.of(List.of(allTargeted)));

            assertThat(noticeService.getActiveUrgentNotices(DeviceType.IOS)).containsExactly(allTargeted);
            assertThat(noticeService.getActiveUrgentNotices(DeviceType.ANDROID)).containsExactly(allTargeted);
            assertThat(noticeService.getActiveUrgentNotices(DeviceType.WEB)).containsExactly(allTargeted);
        }

        @Test
        @DisplayName("요청 플랫폼과 무관한 공고는 제외된다 — 웹은 APP_UPDATE(IOS/ANDROID 전용)를 못 받는다")
        void webPlatform_excludesAppUpdateNotices() {
            NoticeResponse appUpdate = NoticeResponse.of(
                    1L, NoticeType.APP_UPDATE, "업데이트 안내", "업데이트", LocalDateTime.now(), LocalDateTime.now().plusDays(1),
                    null, NoticeUpdatePolicy.RECOMMENDED, List.of(DeviceType.IOS, DeviceType.ANDROID), MemberType.AUDIENCE, AppVersionResponse.from(TEST_APP_VERSION));
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.of(List.of(appUpdate)));

            List<NoticeResponse> result = noticeService.getActiveUrgentNotices(DeviceType.WEB);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("필터링은 캐시(getActiveUrgentNotices() 전체 목록) 위에서 수행되고 별도 캐시 조회를 늘리지 않는다")
        void filtersOnTopOfSharedCache_doesNotAddExtraCacheLookup() {
            NoticeResponse notice = NoticeResponse.of(
                    1L, NoticeType.URGENT, "긴급 공지", "안내", LocalDateTime.now(), LocalDateTime.now().plusHours(1),
                    null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, AppVersionResponse.from(TEST_APP_VERSION));
            when(noticeRedisService.getUrgentNotices()).thenReturn(Optional.of(List.of(notice)));

            noticeService.getActiveUrgentNotices(DeviceType.IOS);

            verify(noticeRedisService, times(1)).getUrgentNotices();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getLatestNotice — performanceId 기반 취소 환불 규정
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getLatestNotice(performanceId) — 취소 환불 규정")
    class GetLatestNoticeCancelRefundTests {

        @Test
        @DisplayName("price=null(무료 공연) → CANCEL_REFUND_FREE 공고를 반환한다")
        void getLatestNotice_freePerformance_nullPrice_returnsFreeType() {
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(buildPerformance(null));
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "제목", "무료 취소 규정",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.CANCEL_REFUND_FREE))
                    .thenReturn(Optional.of(notice));

            NoticeResponse result = noticeService.getLatestNotice(PERFORMANCE_ID, null);

            assertThat(result.getType()).isEqualTo(NoticeType.CANCEL_REFUND_FREE);
            assertThat(result.getContent()).isEqualTo("무료 취소 규정");
        }

        @Test
        @DisplayName("price=0(무료 공연) → CANCEL_REFUND_FREE 공고를 반환한다")
        void getLatestNotice_freePerformance_zeroPrice_returnsFreeType() {
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(buildPerformance(0L));
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "제목", "무료 취소 규정",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.CANCEL_REFUND_FREE))
                    .thenReturn(Optional.of(notice));

            NoticeResponse result = noticeService.getLatestNotice(PERFORMANCE_ID, null);

            assertThat(result.getType()).isEqualTo(NoticeType.CANCEL_REFUND_FREE);
        }

        @Test
        @DisplayName("price>0(유료 공연) → CANCEL_REFUND_PAID 공고를 반환한다")
        void getLatestNotice_paidPerformance_returnsPaidType() {
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(buildPerformance(50_000L));
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_PAID, "제목", "유료 취소 규정",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.CANCEL_REFUND_PAID))
                    .thenReturn(Optional.of(notice));

            NoticeResponse result = noticeService.getLatestNotice(PERFORMANCE_ID, null);

            assertThat(result.getType()).isEqualTo(NoticeType.CANCEL_REFUND_PAID);
            // task.md 3번 — CANCEL_REFUND_PAID는 관리자가 쓴 본문 뒤에 코드 상수(RefundPolicy)로
            // 생성한 환불 비율 표가 자동으로 덧붙는다(DB의 content 자체는 바뀌지 않음).
            assertThat(result.getContent()).startsWith("유료 취소 규정").contains(RefundPolicy.describe());
        }

        @Test
        @DisplayName("task.md 3번 — 무료 공연(CANCEL_REFUND_FREE)은 환불 비율 표를 덧붙이지 않는다(환불할 금액 자체가 없으므로)")
        void getLatestNotice_freePerformance_doesNotAppendRefundPolicyTable() {
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(buildPerformance(0L));
            Notice notice = new Notice(null, NoticeType.CANCEL_REFUND_FREE, "제목", "무료 취소 규정",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.CANCEL_REFUND_FREE))
                    .thenReturn(Optional.of(notice));

            NoticeResponse result = noticeService.getLatestNotice(PERFORMANCE_ID, null);

            assertThat(result.getContent()).isEqualTo("무료 취소 규정");
        }

        @Test
        @DisplayName("해당 공연 유형의 공고가 없으면 RuntimeException이 발생한다")
        void getLatestNotice_noticeNotFound_throwsRuntimeException() {
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(buildPerformance(null));
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(any())).thenReturn(Optional.empty());

            assertThatThrownBy(() -> noticeService.getLatestNotice(PERFORMANCE_ID, null))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("취소 환불 규정이 존재하지 않습니다");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getLatestNotice — type=SETTLEMENT_GUIDE 정산 안내
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getLatestNotice(type=SETTLEMENT_GUIDE) — 정산 안내")
    class GetLatestNoticeSettlementGuideTests {

        @Test
        @DisplayName("CREATOR 회원이면 정산 안내 공고를 반환한다")
        void getLatestNotice_creatorMember_returnsSettlementGuide() {
            when(memberService.securityMemberRead()).thenReturn(buildMember(MemberType.CREATOR));
            Notice notice = new Notice(null, NoticeType.SETTLEMENT_GUIDE, "제목", "정산 안내 내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.SETTLEMENT_GUIDE))
                    .thenReturn(Optional.of(notice));

            NoticeResponse result = noticeService.getLatestNotice(null, NoticeType.SETTLEMENT_GUIDE);

            assertThat(result.getType()).isEqualTo(NoticeType.SETTLEMENT_GUIDE);
            assertThat(result.getContent()).isEqualTo("정산 안내 내용");
        }

        @Test
        @DisplayName("MASTER 회원이면 정산 안내 공고를 반환한다")
        void getLatestNotice_masterMember_returnsSettlementGuide() {
            when(memberService.securityMemberRead()).thenReturn(buildMember(MemberType.MASTER));
            Notice notice = new Notice(null, NoticeType.SETTLEMENT_GUIDE, "제목", "정산 안내 내용",
                    LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION);
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.SETTLEMENT_GUIDE))
                    .thenReturn(Optional.of(notice));

            NoticeResponse result = noticeService.getLatestNotice(null, NoticeType.SETTLEMENT_GUIDE);

            assertThat(result.getType()).isEqualTo(NoticeType.SETTLEMENT_GUIDE);
        }

        @Test
        @DisplayName("AUDIENCE 회원이면 RuntimeException이 발생한다")
        void getLatestNotice_audienceMember_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(buildMember(MemberType.AUDIENCE));

            assertThatThrownBy(() -> noticeService.getLatestNotice(null, NoticeType.SETTLEMENT_GUIDE))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("크리에이터 이상의 권한");
        }

        @Test
        @DisplayName("정산 안내 공고가 존재하지 않으면 RuntimeException이 발생한다")
        void getLatestNotice_settlementGuideNotFound_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(buildMember(MemberType.CREATOR));
            when(noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.SETTLEMENT_GUIDE))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> noticeService.getLatestNotice(null, NoticeType.SETTLEMENT_GUIDE))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("정산 방법 안내가 존재하지 않습니다");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getLatestNotice — 잘못된 파라미터 조합
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getLatestNotice — 잘못된 파라미터 조합")
    class GetLatestNoticeInvalidParamsTests {

        @Test
        @DisplayName("performanceId=null, type=CANCEL_REFUND_FREE → IllegalArgumentException")
        void getLatestNotice_nullPerformanceIdAndNonSettlementType_throwsIllegalArgumentException() {
            assertThatThrownBy(() -> noticeService.getLatestNotice(null, NoticeType.CANCEL_REFUND_FREE))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("performanceId 또는 type(SETTLEMENT_GUIDE)");
        }

        @Test
        @DisplayName("performanceId=null, type=null → IllegalArgumentException")
        void getLatestNotice_bothNull_throwsIllegalArgumentException() {
            assertThatThrownBy(() -> noticeService.getLatestNotice(null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("performanceId 또는 type(SETTLEMENT_GUIDE)");
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private NoticeCreateRequest buildRequest(NoticeType type, String title, String content) {
        NoticeCreateRequest req = new NoticeCreateRequest();
        ReflectionTestUtils.setField(req, "type", type);
        ReflectionTestUtils.setField(req, "title", title);
        ReflectionTestUtils.setField(req, "content", content);
        ReflectionTestUtils.setField(req, "memberType", MemberType.AUDIENCE);
        ReflectionTestUtils.setField(req, "appVersionId", 1L);
        return req;
    }

    private NoticeCreateRequest buildUrgentRequest(String content, LocalDateTime expireDate, List<DeviceType> targetPlatforms) {
        return buildUrgentRequestWithUpdatePolicy(content, expireDate, null, targetPlatforms);
    }

    private NoticeCreateRequest buildUrgentRequestWithUpdatePolicy(String content, LocalDateTime expireDate,
                                                                    NoticeUpdatePolicy updatePolicy, List<DeviceType> targetPlatforms) {
        NoticeCreateRequest req = buildRequest(NoticeType.URGENT, "긴급 공지", content);
        ReflectionTestUtils.setField(req, "expireDate", expireDate);
        ReflectionTestUtils.setField(req, "updatePolicy", updatePolicy);
        ReflectionTestUtils.setField(req, "targetPlatforms", targetPlatforms);
        return req;
    }

    private NoticeCreateRequest buildAppUpdateRequest(String content, LocalDateTime expireDate,
                                                        NoticeUpdatePolicy updatePolicy, List<DeviceType> targetPlatforms) {
        NoticeCreateRequest req = buildRequest(NoticeType.APP_UPDATE, "업데이트 안내", content);
        ReflectionTestUtils.setField(req, "expireDate", expireDate);
        ReflectionTestUtils.setField(req, "updatePolicy", updatePolicy);
        ReflectionTestUtils.setField(req, "targetPlatforms", targetPlatforms);
        return req;
    }

    // task.md(공지 관련 추가 지시 5번) — MAINTENANCE 타입 요청. expireDate가 점검 종료 시각을 겸한다.
    private NoticeCreateRequest buildMaintenanceRequest(String content, LocalDateTime maintenanceStartDate,
                                                          LocalDateTime expireDate, List<DeviceType> targetPlatforms) {
        NoticeCreateRequest req = buildRequest(NoticeType.MAINTENANCE, "점검 안내", content);
        ReflectionTestUtils.setField(req, "expireDate", expireDate);
        ReflectionTestUtils.setField(req, "maintenanceStartDate", maintenanceStartDate);
        ReflectionTestUtils.setField(req, "targetPlatforms", targetPlatforms);
        return req;
    }

    private NoticeUpdateRequest buildUpdateRequest(NoticeType type, String title, String content, LocalDateTime expireDate,
                                                     NoticeUpdatePolicy updatePolicy, LocalDateTime maintenanceStartDate,
                                                     List<DeviceType> targetPlatforms) {
        NoticeUpdateRequest req = new NoticeUpdateRequest();
        ReflectionTestUtils.setField(req, "type", type);
        ReflectionTestUtils.setField(req, "title", title);
        ReflectionTestUtils.setField(req, "content", content);
        ReflectionTestUtils.setField(req, "expireDate", expireDate);
        ReflectionTestUtils.setField(req, "updatePolicy", updatePolicy);
        ReflectionTestUtils.setField(req, "maintenanceStartDate", maintenanceStartDate);
        ReflectionTestUtils.setField(req, "targetPlatforms", targetPlatforms);
        ReflectionTestUtils.setField(req, "memberType", MemberType.AUDIENCE);
        ReflectionTestUtils.setField(req, "appVersionId", 1L);
        return req;
    }

    private NoticeUpdateRequest buildMaintenanceUpdateRequest(String content, LocalDateTime maintenanceStartDate,
                                                                LocalDateTime expireDate, List<DeviceType> targetPlatforms) {
        return buildUpdateRequest(NoticeType.MAINTENANCE, "점검 안내", content, expireDate, null, maintenanceStartDate, targetPlatforms);
    }

    private Performance buildPerformance(Long price) {
        Performance perf = Performance.builder()
                .title("테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(1))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        if (price != null) {
            ReflectionTestUtils.setField(perf, "price", price);
        }
        return perf;
    }

    private Member buildMember(MemberType memberType) {
        return Member.builder()
                .email("test@test.com")
                .nickName("테스터")
                .memberType(memberType)
                .memberStatus(MemberStatus.COMPLETE)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
    }
}
