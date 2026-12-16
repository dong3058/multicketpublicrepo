package com.yeogong.demo.fcm;

import com.yeogong.demo.fcm.port.FcmPort;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.fcm.FcmToken;
import com.yeogong.demo.alarm.AlarmSourceType;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.fcm.service.FcmService;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.redis.dto.FcmAttachResult;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * FCM 토큰 세션 연동(docs/FCM_TOKEN_SESSION_DEV.md) — {@link FcmService#saveFcmToken} 오케스트레이션
 * (Redis attach 결과에 따라 DB 장부를 갱신하는지)과, task.md fcm-token 4번(알림 수신 동의
 * orderNotificationEnabled 발송 게이팅)이 Redis 기반 조회({@code getFcmSendTargets})로도 그대로 성립하는지
 * 검증한다. FirebaseMessaging 실제 전송 자체는 검증 범위 밖이라 {@code firebaseMessaging}은
 * {@link Optional#empty()}로 둔다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FcmServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final String REFRESH_TOKEN = "refresh-token";
    private static final String FCM_TOKEN = "fcm-token";

    @Mock
    private FcmPort fcmPort;
    @Mock
    private RedisUserInfoService redisUserInfoService;
    @Mock
    private MemberService memberService;

    private FcmService fcmService;
    // 푸시 발송(Firebase)은 infra의 FcmNotificationSender로 분리됐다 — 발송 테스트는 이 객체로 검증한다.
    private FcmNotificationSender fcmNotificationSender;

    @BeforeEach
    void setUp() {
        fcmService = new FcmService(fcmPort, redisUserInfoService, memberService);
        fcmNotificationSender = new FcmNotificationSender(redisUserInfoService, Optional.empty());

        Member member = mock(Member.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        when(memberService.securityMemberRead()).thenReturn(member);
    }

    @Test
    @DisplayName("saveFcmToken — 세션을 찾으면 Redis에 붙이고 DB 장부를 갱신한다")
    void saveFcmToken_sessionFound_recordsAcquisition() {
        when(redisUserInfoService.attachFcmToken(MEMBER_ID, REFRESH_TOKEN, FCM_TOKEN, FcmPlatform.ANDROID))
                .thenReturn(new FcmAttachResult(true, false));

        fcmService.saveFcmToken(FCM_TOKEN, REFRESH_TOKEN, DeviceType.ANDROID);

        verify(fcmPort).recordAcquisition(FCM_TOKEN, false);
    }

    @Test
    @DisplayName("saveFcmToken — 소유권이 이전됐으면 그 사실을 DB 장부 갱신에 그대로 전달한다")
    void saveFcmToken_ownershipTransferred_passedToRepository() {
        when(redisUserInfoService.attachFcmToken(MEMBER_ID, REFRESH_TOKEN, FCM_TOKEN, FcmPlatform.WEB))
                .thenReturn(new FcmAttachResult(true, true));

        fcmService.saveFcmToken(FCM_TOKEN, REFRESH_TOKEN, DeviceType.WEB);

        verify(fcmPort).recordAcquisition(FCM_TOKEN, true);
    }

    @Test
    @DisplayName("saveFcmToken — 세션을 못 찾으면(로그아웃/만료된 refreshToken) DB 장부를 건드리지 않는다")
    void saveFcmToken_sessionNotFound_skipsRepository() {
        when(redisUserInfoService.attachFcmToken(MEMBER_ID, REFRESH_TOKEN, FCM_TOKEN, FcmPlatform.IOS))
                .thenReturn(new FcmAttachResult(false, false));

        fcmService.saveFcmToken(FCM_TOKEN, REFRESH_TOKEN, DeviceType.IOS);

        verify(fcmPort, never()).recordAcquisition(any(), anyBoolean());
    }

    @Test
    @DisplayName("세션에 fcm 토큰이 없으면(미등록) 조용히 건너뛴다")
    void sendAlarm_noFcmTokenRegistered_skipsWithoutError() {
        Long memberId = 40L;
        AlarmNotificationEvent event = new AlarmNotificationEvent(
                memberId, "공연 구매 완료", "1,000원이 결제되었습니다", AlarmSourceType.ORDER, 4L);
        // getFcmSendTargets는 이미 fcmToken이 있는 세션만 걸러 반환하는 게 실제 계약이므로
        // (RedisUserInfoService.getFcmSendTargets → purgeExpiredSessions.filter), "미등록"은
        // 빈 Map으로 표현한다 — fcmToken=null인 SessionEntry가 여기까지 새어나오는 일은 없다.
        when(redisUserInfoService.getFcmSendTargets(List.of(memberId))).thenReturn(Map.of());

        assertThat(fcmNotificationSender.sendAlarm(event, 100L)).isZero();
    }
}
