package com.yeogong.demo.fcm.service;

import com.yeogong.demo.fcm.port.FcmPort;
import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.fcm.FcmToken;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.redis.dto.FcmAttachResult;
import com.yeogong.demo.member.port.MemberAuthStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * FCM 토큰 등록과 유효성 확인. 실제 푸시 발송(Firebase)은 infra 모듈의 {@code FcmNotificationSender}가 한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FcmService {
    private final FcmPort fcmPort;
    private final MemberAuthStore redisUserInfoService;
    private final MemberService memberService;

    /**
     * FCM 토큰 (재)등록. "이 fcm 토큰이 어느 세션(기기)의 것인지"를 알아야 소유권 이전을 판단할
     * 수 있으므로, 로그인 시 발급된 refreshToken을 함께 받는다(FcmController가 웹은 쿠키,
     * 앱은 body에서 추출).
     */
    public void saveFcmToken(String token, String refreshToken, DeviceType deviceType) {
        Member member = memberService.securityMemberRead();
        FcmAttachResult result = redisUserInfoService.attachFcmToken(
                member.getId(), refreshToken, token, FcmPlatform.from(deviceType));
        if (!result.sessionFound()) {
            // access 토큰은 아직 살아있는데 refresh 세션이 이미 로그아웃/만료/밀려난 드문 경우 —
            // 이 등록은 어느 세션에도 못 붙었으므로 DB 장부도 갱신하지 않는다. 클라이언트는 다음
            // 재로그인/재발급 때 자연히 다시 등록하게 되므로 굳이 에러 응답으로 만들지 않는다.
            log.warn("fcm 토큰 등록 실패 - memberId:{}의 살아있는 세션에서 refreshToken을 찾지 못함", member.getId());
            return;
        }
        fcmPort.recordAcquisition(token, result.ownershipTransferred());
    }

    /**
     * 이 fcm 토큰이 지금 유효한지(=어떤 로그인 세션에 귀속되어 있는지) 확인한다({@code GET
     * /api/fcm/token/valid}). 소유자가 누구인지는 클라이언트에 노출하지 않고 유효/무효 여부만 알려준다.
     */
    public boolean isFcmTokenValid(String token) {
        return redisUserInfoService.isFcmTokenValid(token);
    }
}
