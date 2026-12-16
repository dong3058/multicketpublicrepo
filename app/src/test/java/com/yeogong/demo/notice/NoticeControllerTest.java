package com.yeogong.demo.notice;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.controller.NoticeController;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.notice.dto.NoticeResponse;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NoticeControllerTest {

    @Mock private NoticeService noticeService;
    @Mock private DeviceTypeResolver deviceTypeResolver;

    @InjectMocks private NoticeController noticeController;

    private static final AppVersionResponse TEST_APP_VERSION_RESPONSE = AppVersionResponse.of(
            1L, AppPlatform.IOS, "1.0.0", LocalDate.now(), null, LocalDateTime.now());

    // ════════════════════════════════════════════════════════════════════
    //  GET /notice/urgent — 긴급 공지 폴링 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getUrgentNotice — 긴급 공지 폴링 조회")
    class GetUrgentNoticeTests {

        @Test
        @DisplayName("활성 긴급 공지가 있으면 200과 함께 (요청 플랫폼 기준으로 필터링된) 목록을 그대로 반환한다")
        void getUrgentNotice_present_returns200WithFilteredNotices() {
            NoticeResponse urgent = NoticeResponse.of(
                    1L, NoticeType.URGENT, "긴급 공지", "서버 장애 안내", LocalDateTime.now(), LocalDateTime.now().plusHours(1),
                    null, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, TEST_APP_VERSION_RESPONSE);
            when(deviceTypeResolver.resolve(any())).thenReturn(DeviceType.IOS);
            when(noticeService.getActiveUrgentNotices(DeviceType.IOS)).thenReturn(List.of(urgent));

            ResponseEntity<List<NoticeResponse>> result = noticeController.getUrgentNotice(new MockHttpServletRequest());

            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).containsExactly(urgent);
        }

        @Test
        @DisplayName("활성 긴급 공지가 없으면 200과 함께 빈 배열을 반환한다")
        void getUrgentNotice_absent_returns200WithEmptyBody() {
            when(deviceTypeResolver.resolve(any())).thenReturn(DeviceType.WEB);
            when(noticeService.getActiveUrgentNotices(DeviceType.WEB)).thenReturn(List.of());

            ResponseEntity<List<NoticeResponse>> result = noticeController.getUrgentNotice(new MockHttpServletRequest());

            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).isEmpty();
        }

        @Test
        @DisplayName("User-Agent로 판별한 플랫폼을 그대로 서비스에 넘긴다")
        void getUrgentNotice_delegatesResolvedPlatformToService() {
            MockHttpServletRequest request = new MockHttpServletRequest();
            when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.ANDROID);
            when(noticeService.getActiveUrgentNotices(DeviceType.ANDROID)).thenReturn(List.of());

            noticeController.getUrgentNotice(request);

            verify(noticeService).getActiveUrgentNotices(DeviceType.ANDROID);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  GET /notice — 최신 공고 조회 (performanceId / type 위임)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getLatestNotice — 최신 공고 조회")
    class GetLatestNoticeTests {

        @Test
        @DisplayName("performanceId를 그대로 서비스에 위임하고 결과를 200으로 반환한다")
        void getLatestNotice_withPerformanceId_delegatesAndReturns200() {
            NoticeResponse response = NoticeResponse.of(
                    2L, NoticeType.CANCEL_REFUND_FREE, "취소 환불 규정", "무료 취소 규정", LocalDateTime.now(), LocalDateTime.now().plusYears(1),
                    null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION_RESPONSE);
            when(noticeService.getLatestNotice(10L, null)).thenReturn(response);

            ResponseEntity<NoticeResponse> result = noticeController.getLatestNotice(10L, null);

            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).isEqualTo(response);
            verify(noticeService).getLatestNotice(10L, null);
        }

        @Test
        @DisplayName("type을 그대로 서비스에 위임하고 결과를 200으로 반환한다")
        void getLatestNotice_withType_delegatesAndReturns200() {
            NoticeResponse response = NoticeResponse.of(
                    3L, NoticeType.SETTLEMENT_GUIDE, "정산 안내", "정산 안내", LocalDateTime.now(), LocalDateTime.now().plusYears(1),
                    null, null, null, MemberType.AUDIENCE, TEST_APP_VERSION_RESPONSE);
            when(noticeService.getLatestNotice(null, NoticeType.SETTLEMENT_GUIDE)).thenReturn(response);

            ResponseEntity<NoticeResponse> result = noticeController.getLatestNotice(null, NoticeType.SETTLEMENT_GUIDE);

            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).isEqualTo(response);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  GET /notice/list — task.md(공지 관련 추가 지시 6번) 일반 화면 목록 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getPublicList — 일반 화면용 공고 목록 조회")
    class GetPublicListTests {

        @Test
        @DisplayName("요청을 그대로 서비스에 위임하고 결과를 200으로 반환한다")
        void getPublicList_delegatesAndReturns200() {
            NoticePublicListRequest request = new NoticePublicListRequest();
            NoticePublicListResponse response = new NoticePublicListResponse(List.of(), false);
            when(noticeService.getPublicList(request)).thenReturn(response);

            ResponseEntity<NoticePublicListResponse> result = noticeController.getPublicList(request);

            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).isEqualTo(response);
            verify(noticeService).getPublicList(request);
        }
    }
}
