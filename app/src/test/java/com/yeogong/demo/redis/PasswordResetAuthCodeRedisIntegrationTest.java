package com.yeogong.demo.redis;

import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.redis.service.RedisUserInfoService;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 비밀번호 재설정 인증 코드 검증 Lua(checkPasswordResetAuthCode)를 실제 Redis에서 확인한다 —
 * 코드 비교, 실패 횟수 증가, 5회 도달 시 관련 키 전체 삭제가 한 번의 호출로 원자적으로 처리되는지 본다.
 */
@SpringBootTest
@ActiveProfiles("test")
class PasswordResetAuthCodeRedisIntegrationTest {

    @Autowired private RedisUserInfoService redisUserInfoService;
    @Autowired private StringRedisTemplate redis;

    @MockBean private KopisScheduler kopisScheduler;

    private final String email = "pwreset-" + UUID.randomUUID() + "@test.com";
    private final String authCodeKey = "member-authcode-key-" + email;
    private final String verifiedKey = "member-password-reset-verified-" + email;
    private final String failKey = "member-password-reset-fail-" + email;

    @AfterEach
    void cleanup() {
        redis.delete(List.of(authCodeKey, verifiedKey, failKey));
    }

    @Test
    @DisplayName("코드가 맞으면 0을 반환하고 인증코드는 지워지며 인증완료 플래그가 세워진다")
    void success_marksVerified_andConsumesCode() {
        redisUserInfoService.createAuthCode(email, "123456");

        long result = redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "123456");

        assertThat(result).isEqualTo(RedisUserInfoService.PASSWORD_RESET_VERIFIED);
        assertThat(redis.hasKey(authCodeKey)).isFalse();
        assertThat(redis.hasKey(verifiedKey)).isTrue();
        assertThat(redis.hasKey(failKey)).isFalse();
    }

    @Test
    @DisplayName("코드가 틀리면 실패 횟수(1~4)를 반환하고, 인증코드는 남아 있으며 카운터에 1시간 이내 TTL이 붙는다")
    void mismatch_returnsFailCount_keepsCode() {
        redisUserInfoService.createAuthCode(email, "123456");

        assertThat(redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "000000")).isEqualTo(1L);
        assertThat(redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "000001")).isEqualTo(2L);

        assertThat(redis.hasKey(authCodeKey)).isTrue();
        assertThat(redis.hasKey(verifiedKey)).isFalse();
        Long ttl = redis.getExpire(failKey);
        assertThat(ttl).isPositive().isLessThanOrEqualTo(3600L);
    }

    @Test
    @DisplayName("5번째 실패는 -1(잠금 신호)을 반환하고 인증코드/인증완료 플래그/카운터를 전부 지운다")
    void fifthFailure_locksAndClearsEverything() {
        redisUserInfoService.createAuthCode(email, "123456");
        for (int i = 1; i <= 4; i++) {
            assertThat(redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "00000" + i))
                    .isEqualTo((long) i);
        }

        long result = redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "000009");

        assertThat(result).isEqualTo(RedisUserInfoService.PASSWORD_RESET_LOCKED);
        assertThat(redis.hasKey(authCodeKey)).isFalse();
        assertThat(redis.hasKey(verifiedKey)).isFalse();
        assertThat(redis.hasKey(failKey)).isFalse();
    }

    @Test
    @DisplayName("잠금 직후에는 카운터가 비어 있어 1시간 제한이 남지 않는다 - 다음 시도는 다시 1회차")
    void afterLock_noResidualLimit() {
        redisUserInfoService.createAuthCode(email, "123456");
        for (int i = 0; i < 5; i++) {
            redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "bad" + i);
        }

        redisUserInfoService.createAuthCode(email, "654321");
        long result = redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "bad");

        assertThat(result).isEqualTo(1L);
    }

    @Test
    @DisplayName("실패 후 성공하면 카운터가 지워진다")
    void successAfterFailures_clearsCounter() {
        redisUserInfoService.createAuthCode(email, "123456");
        redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "000000");
        redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "000001");

        long result = redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "123456");

        assertThat(result).isEqualTo(RedisUserInfoService.PASSWORD_RESET_VERIFIED);
        assertThat(redis.hasKey(failKey)).isFalse();
    }

    @Test
    @DisplayName("인증코드가 없거나 만료된 경우에도 실패로 센다")
    void noCode_countsAsFailure() {
        long result = redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, "123456");

        assertThat(result).isEqualTo(1L);
    }
}
