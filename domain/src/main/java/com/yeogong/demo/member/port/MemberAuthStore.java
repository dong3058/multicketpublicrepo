package com.yeogong.demo.member.port;

import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.redis.dto.FcmAttachResult;
import com.yeogong.demo.redis.dto.SessionEntry;
import java.util.List;
import java.util.Map;

/**
 * 회원 로그인 세션·FCM 토큰·인증 코드·회원 정보 캐시·로그인 실패 횟수 저장소(Redis).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code RedisUserInfoService}이다.</p>
 */
public interface MemberAuthStore {

    int MAX_PASSWORD_RESET_FAIL_COUNT = 5;
    long PASSWORD_RESET_VERIFIED = 0L;
    long PASSWORD_RESET_LOCKED = -1L;
    int MAX_AUTH_CODE_FAIL_COUNT = 5;
    int MAX_FROZEN_AUTH_MAIL_PER_HOUR = 5;
    /** 회원 한 명이 동시에 로그인 상태를 유지할 수 있는 최대 기기(refresh 세션) 수. */
    int MAX_LOGIN_SESSIONS = 3;
    int MAX_LOGIN_FAIL_COUNT = 5;
    int MAX_PASSWORD_CHANGE_FAIL_COUNT = 5;

    void setLoginUserInfo(Long id, String member, String refreshToken);

    boolean logOutSession(Long id, String refreshToken);

    void logOutAllDevices(Long id);

    boolean isActiveSession(Long memberId, String refreshToken);

    FcmAttachResult attachFcmToken(Long memberId, String refreshToken, String fcmToken, FcmPlatform platform);

    void detachFcmToken(String fcmToken);

    boolean isFcmTokenValid(String fcmToken);

    Map<Long, List<SessionEntry>> getFcmSendTargets(List<Long> memberIds);

    void setRedisUserInfo(Long id,String member);

    String getUserInfo(Long id);

    void createAuthCode(String email,String authCode);

    boolean issueFrozenAuthCode(String email, String authCode);

    void checkAuthCodeAndMarkVerified(String email, String authCode);

    Boolean checkAndDeleteEmailVerified(String email);

    long checkAuthCodeAndMarkPasswordResetVerified(String email, String authCode);

    Boolean checkAndDeletePasswordResetVerified(String email);

    void saveIdentityVerification(Long memberId, String identityVerificationId);

    String getAndDeleteIdentityVerification(Long memberId);

    void saveEmailFindVerification(String identityVerificationId);

    boolean getAndDeleteEmailFindVerification(String identityVerificationId);

    Long incrementLoginFailCount(String email);

    void resetLoginFailCount(String email);

    Long incrementPasswordChangeFailCount(Long memberId);

    void resetPasswordChangeFailCount(Long memberId);

    void evictMemberInfo(Long memberId);

    void rotateMemberInfoGeneration(Long newGeneration);

    void evictKeysByPattern(String pattern);
}
