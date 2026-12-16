package com.yeogong.demo.redis.dto;

import com.yeogong.demo.fcm.FcmPlatform;

/**
 * 회원별 refresh 세션 FIFO 리스트({@code member-refresh-sessions-{memberId}})의 원소 하나를 나타낸다.
 * 예전엔 리스트 원소가 refresh JWT 문자열 그 자체였지만, FCM 토큰이 "같은 기기/브라우저에 귀속"되는
 * 특성을 반영하기 위해(task.md — fcm 토큰 세션 연동) 세션(기기) 하나가 갖는 refresh 토큰과 그 기기에
 * 등록된 FCM 토큰·플랫폼을 함께 묶어 JSON으로 저장한다. {@code RedisUserInfoService}가 Jackson으로
 * (역)직렬화한다.
 *
 * <p>{@code fcmToken}/{@code platform}은 로그인 직후엔 둘 다 {@code null}이다 — FCM 토큰은 로그인
 * 흐름이 아니라 별도의 {@code POST /api/fcm/token} 등록 시점에만 채워진다(그래야 로그인 자체는 OS
 * 판별 없이 가볍게 유지된다).</p>
 */
public record SessionEntry(String refreshToken, String fcmToken, FcmPlatform platform) {

    public SessionEntry withFcmToken(String fcmToken, FcmPlatform platform) {
        return new SessionEntry(refreshToken, fcmToken, platform);
    }

    public SessionEntry withoutFcmToken() {
        return new SessionEntry(refreshToken, null, null);
    }
}
