package com.yeogong.demo.redis;

import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LoginFailRedisServiceTest {

    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private StringRedisTemplate stringRedisTemplate;

    @InjectMocks private RedisUserInfoService redisUserInfoService;

    private static final String EMAIL = "test@example.com";

    @Test
    @DisplayName("incrementLoginFailCount — Redis Lua 스크립트가 반환한 횟수를 그대로 반환한다")
    void incrementLoginFailCount_returnsCountFromRedis() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any()))
                .thenReturn(3L);

        Long count = redisUserInfoService.incrementLoginFailCount(EMAIL);

        assertThat(count).isEqualTo(3L);
    }

    @Test
    @DisplayName("incrementLoginFailCount — 카운터 TTL은 1시간(3600초), 최대 횟수는 5로 스크립트에 넘긴다")
    void incrementLoginFailCount_passesOneHourTtl() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any()))
                .thenReturn(1L);

        redisUserInfoService.incrementLoginFailCount(EMAIL);

        verify(stringRedisTemplate).execute(any(DefaultRedisScript.class), anyList(), eq("3600"), eq("5"));
    }

    @Test
    @DisplayName("incrementPasswordChangeFailCount — 회원 id 키(member-password-change-fail-{id})에 로그인 실패와 같은 1시간 TTL, 최대 5회로 실행한다")
    void incrementPasswordChangeFailCount_passesOneHourTtl() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any()))
                .thenReturn(2L);

        Long count = redisUserInfoService.incrementPasswordChangeFailCount(7L);

        assertThat(count).isEqualTo(2L);
        verify(stringRedisTemplate).execute(any(DefaultRedisScript.class),
                eq(List.of("member-password-change-fail-7")), eq("3600"), eq("5"));
    }

    @Test
    @DisplayName("incrementLoginFailCount — Lua가 0을 반환하면 계정 잠금 신호(0)를 그대로 반환한다")
    void incrementLoginFailCount_returns0_whenLuaSignalsLock() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any()))
                .thenReturn(0L);

        Long count = redisUserInfoService.incrementLoginFailCount(EMAIL);

        assertThat(count).isEqualTo(0L);
    }

    @Test
    @DisplayName("incrementLoginFailCount — 올바른 키(member-login-fail-{email})로 Lua 스크립트를 실행한다")
    void incrementLoginFailCount_usesCorrectRedisKey() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any()))
                .thenReturn(1L);

        redisUserInfoService.incrementLoginFailCount(EMAIL);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        verify(stringRedisTemplate).execute(any(DefaultRedisScript.class), keysCaptor.capture(), any(), any());
        assertThat(keysCaptor.getValue()).containsExactly("member-login-fail-" + EMAIL);
    }

    @Test
    @DisplayName("incrementLoginFailCount — Redis가 null을 반환하면 1을 반환한다")
    void incrementLoginFailCount_nullFromRedis_returns1() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any()))
                .thenReturn(null);

        Long count = redisUserInfoService.incrementLoginFailCount(EMAIL);

        assertThat(count).isEqualTo(1L);
    }

    @Test
    @DisplayName("resetLoginFailCount — 올바른 키(member-login-fail-{email})를 삭제한다")
    void resetLoginFailCount_deletesCorrectKey() {
        redisUserInfoService.resetLoginFailCount(EMAIL);

        verify(stringRedisTemplate).delete("member-login-fail-" + EMAIL);
    }

    @Test
    @DisplayName("resetLoginFailCount — delete 외 다른 Redis 연산을 호출하지 않는다")
    void resetLoginFailCount_onlyCallsDelete() {
        redisUserInfoService.resetLoginFailCount(EMAIL);

        verify(stringRedisTemplate).delete(anyString());
        verifyNoMoreInteractions(stringRedisTemplate);
        verifyNoInteractions(redisTemplate);
    }
}
