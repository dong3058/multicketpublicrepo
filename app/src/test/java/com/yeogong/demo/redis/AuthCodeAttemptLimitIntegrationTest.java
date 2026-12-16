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
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 인증코드 입력 시도 제한(checkAuthCodeWithAttemptLimit)과 동결 계정 인증코드 발급 제한(issueFrozenAuthCode)
 * Lua 스크립트가 실제 Redis에서 의도대로 동작하는지 확인한다.
 */
@SpringBootTest
@ActiveProfiles("test")
class AuthCodeAttemptLimitIntegrationTest {

    @Autowired private RedisUserInfoService redisUserInfoService;
    @Autowired private StringRedisTemplate redis;

    @MockBean private KopisScheduler kopisScheduler;

    private final String email = "it-" + UUID.randomUUID() + "@example.com";

    @AfterEach
    void cleanup() {
        redis.delete(List.of(
                "member-authcode-key-" + email,
                "member-authcode-fail-" + email,
                "member-frozen-authmail-count-" + email,
                "member-verified-email-" + email));
    }

    @Test
    @DisplayName("틀릴 때마다 남은 횟수를 알려주고, 5회째 틀리면 코드를 폐기해 맞는 코드로도 통과할 수 없다")
    void wrongCodeFiveTimes_discardsCode() {
        redisUserInfoService.createAuthCode(email, "123456");

        for (int remaining = 4; remaining >= 1; remaining--) {
            assertThatThrownBy(() -> redisUserInfoService.checkAuthCodeAndMarkVerified(email, "000000"))
                    .hasMessageContaining(remaining + "회 남았습니다");
        }
        assertThatThrownBy(() -> redisUserInfoService.checkAuthCodeAndMarkVerified(email, "000000"))
                .hasMessageContaining("폐기");

        assertThat(redis.hasKey("member-authcode-key-" + email)).isFalse();
        assertThat(redis.hasKey("member-authcode-fail-" + email)).isFalse();
        assertThatThrownBy(() -> redisUserInfoService.checkAuthCodeAndMarkVerified(email, "123456"))
                .hasMessageContaining("다시 요청");
    }

    @Test
    @DisplayName("맞는 코드면 인증완료 플래그를 세우고 코드와 실패 횟수를 지운다")
    void correctCode_marksVerifiedAndClearsCounters() {
        redisUserInfoService.createAuthCode(email, "123456");
        assertThatThrownBy(() -> redisUserInfoService.checkAuthCodeAndMarkVerified(email, "000000"));

        redisUserInfoService.checkAuthCodeAndMarkVerified(email, "123456");

        assertThat(redis.hasKey("member-verified-email-" + email)).isTrue();
        assertThat(redis.hasKey("member-authcode-key-" + email)).isFalse();
        assertThat(redis.hasKey("member-authcode-fail-" + email)).isFalse();
    }

    @Test
    @DisplayName("새 코드를 발급하면 이전 코드의 실패 횟수가 초기화된다")
    void newCode_resetsFailCount() {
        redisUserInfoService.createAuthCode(email, "123456");
        assertThatThrownBy(() -> redisUserInfoService.checkAuthCodeAndMarkVerified(email, "000000"));

        redisUserInfoService.createAuthCode(email, "654321");

        assertThatThrownBy(() -> redisUserInfoService.checkAuthCodeAndMarkVerified(email, "000000"))
                .hasMessageContaining("4회 남았습니다");
    }

    @Test
    @DisplayName("동결 계정 코드 — 유효한 코드가 남아 있으면 새로 발급하지 않고, 코드 TTL은 10분이다")
    void frozenCode_notReissuedWhileValid() {
        assertThat(redisUserInfoService.issueFrozenAuthCode(email, "111111")).isTrue();
        assertThat(redisUserInfoService.issueFrozenAuthCode(email, "222222")).isFalse();

        assertThat(redis.opsForValue().get("member-authcode-key-" + email)).isEqualTo("111111");
        assertThat(redis.getExpire("member-authcode-key-" + email, TimeUnit.SECONDS))
                .isBetween(TimeUnit.MINUTES.toSeconds(10) - 5, TimeUnit.MINUTES.toSeconds(10));
    }

    @Test
    @DisplayName("동결 계정 코드 — 1시간에 5회까지만 발급한다")
    void frozenCode_hourlyLimit() {
        for (int i = 0; i < RedisUserInfoService.MAX_FROZEN_AUTH_MAIL_PER_HOUR; i++) {
            // 앞서 발급한 코드가 유효한 동안은 발급되지 않으므로, 코드가 소비된 상황을 흉내 내 지운다.
            redis.delete("member-authcode-key-" + email);
            assertThat(redisUserInfoService.issueFrozenAuthCode(email, "11111" + i)).isTrue();
        }
        redis.delete("member-authcode-key-" + email);

        assertThat(redisUserInfoService.issueFrozenAuthCode(email, "999999")).isFalse();
        assertThat(redis.hasKey("member-authcode-key-" + email)).isFalse();
    }
}
