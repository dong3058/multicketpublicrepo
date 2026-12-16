package com.yeogong.demo.notice.service;

import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.port.NoticePort;
import com.yeogong.demo.notice.service.MaintenanceCacheService.ActiveMaintenance;
import com.yeogong.demo.notice.service.MaintenanceCacheService.ScheduledMaintenance;
import com.yeogong.demo.userlog.domain.DeviceType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MaintenanceCacheService} — 최초 조회 때만 DB(포트)를 읽고 "점검 없음"까지 캐시해 재사용하는지,
 * 시작 전·진행 중·종료 판단, 무효화·플랫폼별 키 분리, 다음 상태 변경 시각에 맞춘 만료 시간 계산을 검증한다.
 * 순수 인메모리 캐시라 포트는 Mockito로 대체한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("MaintenanceCacheService")
class MaintenanceCacheServiceTest {

    @Mock
    private NoticePort noticePort;

    private MaintenanceCacheService cacheService;

    @BeforeEach
    void setUp() {
        cacheService = new MaintenanceCacheService(noticePort);
    }

    @Nested
    @DisplayName("getActiveMaintenance — 조회와 재사용")
    class GetActiveMaintenanceTests {

        @Test
        @DisplayName("점검이 없으면 그 결과도 캐시해 두 번째 조회부터는 DB를 읽지 않는다")
        void noMaintenance_isCachedAfterFirstLookup() {
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any())).thenReturn(Optional.empty());

            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isEmpty();
            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isEmpty();

            verify(noticePort, times(1)).findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any());
        }

        @Test
        @DisplayName("진행 중인 점검은 공고 내용과 종료 시각을 담아 돌려주고 재사용한다")
        void activeMaintenance_isReturnedAndCached() {
            LocalDateTime end = LocalDateTime.now().plusHours(1);
            Notice active = notice("서버 점검", LocalDateTime.now().minusMinutes(5), end);
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.IOS), any())).thenReturn(Optional.of(active));

            Optional<ActiveMaintenance> first = cacheService.getActiveMaintenance(DeviceType.IOS);
            Optional<ActiveMaintenance> second = cacheService.getActiveMaintenance(DeviceType.IOS);

            assertThat(first).contains(new ActiveMaintenance("서버 점검", end));
            assertThat(second).isEqualTo(first);
            verify(noticePort, times(1)).findCurrentOrUpcomingMaintenance(eq(DeviceType.IOS), any());
        }

        @Test
        @DisplayName("아직 시작 전인 점검은 차단 대상으로 돌려주지 않는다")
        void upcomingMaintenance_isNotActive() {
            Notice upcoming = notice("예정 점검", LocalDateTime.now().plusHours(1), LocalDateTime.now().plusHours(2));
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any())).thenReturn(Optional.of(upcoming));

            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isEmpty();
        }

        @Test
        @DisplayName("이미 종료 시각이 지난 점검은 돌려주지 않는다")
        void endedMaintenance_isNotActive() {
            Notice ended = notice("이미 끝난 점검", LocalDateTime.now().minusHours(1), LocalDateTime.now().minusSeconds(1));
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any())).thenReturn(Optional.of(ended));

            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isEmpty();
        }

        @Test
        @DisplayName("플랫폼마다 따로 캐시한다")
        void eachPlatform_isCachedSeparately() {
            Notice android = notice("안드로이드 점검", LocalDateTime.now().minusMinutes(1), LocalDateTime.now().plusHours(1));
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any())).thenReturn(Optional.empty());
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.ANDROID), any())).thenReturn(Optional.of(android));

            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isEmpty();
            assertThat(cacheService.getActiveMaintenance(DeviceType.ANDROID)).isPresent();
        }

        @Test
        @DisplayName("invalidate 후에는 다시 DB를 읽어 새로 등록된 점검을 반영한다")
        void invalidate_reloadsFromDb() {
            Notice urgent = notice("긴급 점검", LocalDateTime.now().minusMinutes(1), LocalDateTime.now().plusHours(1));
            when(noticePort.findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any()))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(urgent));

            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isEmpty();
            cacheService.invalidate(DeviceType.ALL);

            assertThat(cacheService.getActiveMaintenance(DeviceType.ALL)).isPresent();
            verify(noticePort, times(2)).findCurrentOrUpcomingMaintenance(eq(DeviceType.ALL), any());
        }
    }

    @Nested
    @DisplayName("expireAfter — 캐시 만료 시간")
    class ExpireAfterTests {

        private final LocalDateTime now = LocalDateTime.of(2026, 11, 29, 12, 0);

        @Test
        @DisplayName("점검이 없으면 최대 시간(10분)")
        void none_isMaxDuration() {
            assertThat(MaintenanceCacheService.expireAfter(Optional.empty(), now))
                    .isEqualTo(Duration.ofMinutes(10));
        }

        @Test
        @DisplayName("10분 안에 시작할 점검이 있으면 그 시작 시각까지만 캐시한다")
        void upcomingWithinMax_expiresAtStart() {
            ScheduledMaintenance upcoming = new ScheduledMaintenance("예정", now.plusMinutes(3), now.plusHours(1));

            assertThat(MaintenanceCacheService.expireAfter(Optional.of(upcoming), now))
                    .isEqualTo(Duration.ofMinutes(3));
        }

        @Test
        @DisplayName("시작이 10분보다 멀면 최대 시간(10분)")
        void upcomingBeyondMax_isMaxDuration() {
            ScheduledMaintenance upcoming = new ScheduledMaintenance("예정", now.plusHours(2), now.plusHours(3));

            assertThat(MaintenanceCacheService.expireAfter(Optional.of(upcoming), now))
                    .isEqualTo(Duration.ofMinutes(10));
        }

        @Test
        @DisplayName("진행 중이면 10분 안에 끝날 때 그 종료 시각까지만 캐시한다")
        void activeEndingWithinMax_expiresAtEnd() {
            ScheduledMaintenance active = new ScheduledMaintenance("진행", now.minusHours(1), now.plusMinutes(4));

            assertThat(MaintenanceCacheService.expireAfter(Optional.of(active), now))
                    .isEqualTo(Duration.ofMinutes(4));
        }

        @Test
        @DisplayName("이미 끝난 점검이면 0이라 바로 다시 읽는다")
        void alreadyEnded_isZero() {
            ScheduledMaintenance ended = new ScheduledMaintenance("종료", now.minusHours(2), now.minusMinutes(1));

            assertThat(MaintenanceCacheService.expireAfter(Optional.of(ended), now)).isEqualTo(Duration.ZERO);
        }
    }

    private Notice notice(String content, LocalDateTime startDate, LocalDateTime expireDate) {
        Notice notice = mock(Notice.class);
        when(notice.getContent()).thenReturn(content);
        when(notice.getMaintenanceStartDate()).thenReturn(startDate);
        when(notice.getExpireDate()).thenReturn(expireDate);
        return notice;
    }
}
