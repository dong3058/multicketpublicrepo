package com.yeogong.demo.redis;

import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.jwt.JwtUtility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 로그인 Lua 스크립트(setLoginUserInfo)가 실제 Redis에서 TTL을 따로 주고, 세션이 밀려날 때 그 세션의
 * fcm 소유권 역인덱스를 함께 지우는지 확인한다.
 */
@SpringBootTest
@ActiveProfiles("test")
class RedisUserInfoServiceSessionIntegrationTest {

    @Autowired private RedisUserInfoService redisUserInfoService;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JwtUtility jwtUtility;

    @MockBean private KopisScheduler kopisScheduler;

    // 다른 테스트·로컬 데이터와 겹치지 않도록 큰 임의 id를 쓴다.
    private final Long memberId = 900_000_000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000L);
    private final Long otherMemberId = memberId + 1;
    private final String fcmA = "it-fcm-" + UUID.randomUUID();
    private final String fcmB = "it-fcm-" + UUID.randomUUID();

    @AfterEach
    void cleanup() {
        redisUserInfoService.logOutAllDevices(memberId);
        redisUserInfoService.logOutAllDevices(otherMemberId);
        redis.delete(List.of("fcm-token-owner-" + fcmA, "fcm-token-owner-" + fcmB));
    }

    private String login(Long id, String refreshToken) {
        redisUserInfoService.setLoginUserInfo(id, "{}", refreshToken);
        return refreshToken;
    }

    // JWT의 iat/exp가 초 단위라 같은 초에 발급하면 토큰이 동일해져 세션이 구분되지 않는다 — 1초 이상 띄워 발급한다.
    // (유효한 JWT여야 한다: 형식이 깨진 값은 purgeExpiredSessions가 죽은 세션으로 보고 지운다.)
    private String newRefreshToken(Long id) {
        try {
            Thread.sleep(1100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return jwtUtility.genRefreshToken(id);
    }

    @Test
    @DisplayName("로그인하면 회원 정보 캐시는 1일, 세션 리스트는 30일 TTL이 걸린다")
    void login_setsSeparateTtls() {
        login(memberId, jwtUtility.genRefreshToken(memberId));

        String infoKey = redis.keys("member-info-key-*-" + memberId).iterator().next();
        Long infoTtl = redis.getExpire(infoKey, TimeUnit.SECONDS);
        Long sessionTtl = redis.getExpire("member-refresh-sessions-" + memberId, TimeUnit.SECONDS);

        assertThat(infoTtl).isBetween(TimeUnit.DAYS.toSeconds(1) - 60, TimeUnit.DAYS.toSeconds(1));
        assertThat(sessionTtl).isBetween(TimeUnit.DAYS.toSeconds(30) - 60, TimeUnit.DAYS.toSeconds(30));
    }

    @Test
    @DisplayName("세션이 3개를 넘어 밀려나면 그 세션의 fcm 역인덱스도 함께 지운다")
    void login_overflow_removesOwnerIndexOfEvictedSession() {
        String first = login(memberId, newRefreshToken(memberId));
        redisUserInfoService.attachFcmToken(memberId, first, fcmA, FcmPlatform.ANDROID);
        login(memberId, newRefreshToken(memberId));
        String third = login(memberId, newRefreshToken(memberId));
        redisUserInfoService.attachFcmToken(memberId, third, fcmB, FcmPlatform.ANDROID);
        assertThat(redisUserInfoService.isFcmTokenValid(fcmA)).isTrue();

        login(memberId, newRefreshToken(memberId)); // 4번째 — 가장 오래된 first 세션이 밀려난다

        assertThat(redisUserInfoService.isFcmTokenValid(fcmA)).isFalse();
        assertThat(redisUserInfoService.isFcmTokenValid(fcmB)).isTrue();
    }

    @Test
    @DisplayName("logOutSession — 세션을 지우면 true, 이미 없는 토큰이면 false를 돌려주고 fcm 역인덱스도 함께 지운다")
    void logOutSession_returnsWhetherSessionWasRemoved() {
        String token = login(memberId, jwtUtility.genRefreshToken(memberId));
        redisUserInfoService.attachFcmToken(memberId, token, fcmA, FcmPlatform.ANDROID);

        assertThat(redisUserInfoService.logOutSession(memberId, token)).isTrue();
        assertThat(redisUserInfoService.isFcmTokenValid(fcmA)).isFalse();
        assertThat(redisUserInfoService.logOutSession(memberId, token)).isFalse();
    }

    @Test
    @DisplayName("전체 로그아웃(탈퇴)하면 세션·회원 캐시와 이 회원 소유의 fcm 역인덱스를 모두 지우고, 타 회원 소유는 유지한다")
    void logOutAllDevices_removesOwnedOwnerIndexes_keepsOthers() {
        String first = login(memberId, jwtUtility.genRefreshToken(memberId));
        redisUserInfoService.attachFcmToken(memberId, first, fcmA, FcmPlatform.ANDROID);
        String other = login(otherMemberId, jwtUtility.genRefreshToken(otherMemberId));
        redisUserInfoService.attachFcmToken(otherMemberId, other, fcmB, FcmPlatform.ANDROID);
        // fcmB를 member 세션 JSON에도 남겨 "세션엔 있지만 역인덱스는 타 회원 소유"인 상태를 만든다
        redis.opsForList().rightPush("member-refresh-sessions-" + memberId,
                "{\"refreshToken\":\"" + first + "\",\"fcmToken\":\"" + fcmB + "\",\"platform\":\"ANDROID\"}");

        redisUserInfoService.logOutAllDevices(memberId);

        assertThat(redis.hasKey("member-refresh-sessions-" + memberId)).isFalse();
        assertThat(redis.keys("member-info-key-*-" + memberId)).isEmpty();
        assertThat(redisUserInfoService.isFcmTokenValid(fcmA)).isFalse();
        assertThat(redis.opsForValue().get("fcm-token-owner-" + fcmB)).isEqualTo(String.valueOf(otherMemberId));
    }

    @Test
    @DisplayName("밀려난 세션의 fcm 토큰이 이미 다른 회원 소유로 넘어갔다면 역인덱스를 건드리지 않는다")
    void login_overflow_keepsOwnerIndexTakenByAnotherMember() {
        String first = login(memberId, newRefreshToken(memberId));
        redisUserInfoService.attachFcmToken(memberId, first, fcmA, FcmPlatform.ANDROID);
        String otherSession = login(otherMemberId, newRefreshToken(otherMemberId));
        // 같은 기기에서 다른 계정으로 로그인해 fcm 토큰을 등록 — 소유권이 otherMember로 넘어간다
        redisUserInfoService.attachFcmToken(otherMemberId, otherSession, fcmA, FcmPlatform.ANDROID);

        login(memberId, newRefreshToken(memberId));
        login(memberId, newRefreshToken(memberId));
        login(memberId, newRefreshToken(memberId)); // first 세션 밀려남

        assertThat(redis.opsForValue().get("fcm-token-owner-" + fcmA)).isEqualTo(String.valueOf(otherMemberId));
    }
}
