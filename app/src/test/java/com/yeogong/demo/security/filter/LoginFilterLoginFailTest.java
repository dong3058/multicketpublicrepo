package com.yeogong.demo.security.filter;

import com.yeogong.demo.member.domain.FreezeReason;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.LoginFailureCode;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.ApiResponseUtil;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LoginFilterLoginFailTest {

    @Mock private AuthenticationManager authenticationManager;
    @Mock private ObjectMapper objectMapper;
    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private MemberAdvanceRepository memberRepository;
    @Mock private DeviceTypeResolver deviceTypeResolver;
    @Mock private RefreshCookieSupport refreshCookieSupport;

    private LoginFilter loginFilter;

    private static final String EMAIL = "test@example.com";

    @BeforeEach
    void setUp() {
        loginFilter = new LoginFilter(authenticationManager, objectMapper, jwtUtility,
                redisUserInfoService, memberRepository, deviceTypeResolver, refreshCookieSupport);
    }

    @Test
    @DisplayName("BadCredentialsException 발생 시 Lua가 1~4를 반환하면 400 응답, 동결 없음")
    void unsuccessfulAuth_badCredentials_countUnder5_returns400_noFreeze() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.setAttribute("loginEmail", EMAIL);

        when(redisUserInfoService.incrementLoginFailCount(EMAIL)).thenReturn(3L);

        loginFilter.unsuccessfulAuthentication(request, response,
                new BadCredentialsException("bad credentials"));

        assertThat(response.getStatus()).isEqualTo(400);
        verify(memberRepository, never()).freezeMemberByEmail(anyString(), any());
        verify(redisUserInfoService, never()).resetLoginFailCount(anyString());
        // 응답은 한 번만 쓰고, 남은 시도 횟수를 data.remainingAttempts로 함께 내려준다.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ApiResponseUtil<Object>> bodyCaptor = ArgumentCaptor.forClass(ApiResponseUtil.class);
        verify(objectMapper, times(1)).writeValue(any(java.io.Writer.class), bodyCaptor.capture());
        assertThat(bodyCaptor.getValue().getData()).isEqualTo(java.util.Map.of("remainingAttempts", 2L));
    }

    @Test
    @DisplayName("BadCredentialsException 발생 시 Lua가 0을 반환하면 계정 동결 후 423 응답")
    void unsuccessfulAuth_badCredentials_luaReturns0_freezesAccount_returns423() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.setAttribute("loginEmail", EMAIL);

        when(redisUserInfoService.incrementLoginFailCount(EMAIL)).thenReturn(0L);

        loginFilter.unsuccessfulAuthentication(request, response,
                new BadCredentialsException("bad credentials"));

        assertThat(response.getStatus()).isEqualTo(423);
        verify(memberRepository).freezeMemberByEmail(EMAIL, FreezeReason.LOGIN_FAILURE);
        // objectMapper가 mock이라 실제로 바디를 쓰지 않는다(getContentAsString()으로는 검증 불가) —
        // writeValue에 넘어간 인자를 직접 캡처해서 확인한다.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ApiResponseUtil<String>> bodyCaptor = ArgumentCaptor.forClass(ApiResponseUtil.class);
        verify(objectMapper).writeValue(any(java.io.Writer.class), bodyCaptor.capture());
        assertThat(bodyCaptor.getValue().getMsg()).contains("동결");
    }

    @Test
    @DisplayName("계정 동결 시 resetLoginFailCount를 호출하지 않는다 — Lua가 이미 키를 삭제함")
    void unsuccessfulAuth_lock_doesNotCallResetLoginFailCount() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.setAttribute("loginEmail", EMAIL);

        when(redisUserInfoService.incrementLoginFailCount(EMAIL)).thenReturn(0L);

        loginFilter.unsuccessfulAuthentication(request, response,
                new BadCredentialsException("bad credentials"));

        verify(redisUserInfoService, never()).resetLoginFailCount(anyString());
    }

    @Test
    @DisplayName("email 속성이 없으면 실패 횟수 증가 없이 400 응답")
    void unsuccessfulAuth_noEmailAttribute_skipsFailCount_returns400() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        // loginEmail 속성 미설정

        loginFilter.unsuccessfulAuthentication(request, response,
                new BadCredentialsException("bad credentials"));

        assertThat(response.getStatus()).isEqualTo(400);
        verify(redisUserInfoService, never()).incrementLoginFailCount(anyString());
        verify(memberRepository, never()).freezeMemberByEmail(anyString(), any());
    }

    @Test
    @DisplayName("BadCredentialsException 이외의 예외는 401 응답 반환, 실패 횟수 증가 없음")
    void unsuccessfulAuth_nonBadCredentials_returns401_noFailCount() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.setAttribute("loginEmail", EMAIL);

        loginFilter.unsuccessfulAuthentication(request, response,
                new InternalAuthenticationServiceException("존재하지 않는 회원"));

        assertThat(response.getStatus()).isEqualTo(401);
        verify(redisUserInfoService, never()).incrementLoginFailCount(anyString());
        verify(memberRepository, never()).freezeMemberByEmail(anyString(), any());
    }

    @Test
    @DisplayName("BANNED 회원(NonMemberException + MEMBER_BANNED)은 403 응답, data에 코드 그대로 실림")
    void unsuccessfulAuth_banned_returns403() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        loginFilter.unsuccessfulAuthentication(request, response,
                new NonMemberException("정지된 회원입니다", LoginFailureCode.MEMBER_BANNED));

        assertThat(response.getStatus()).isEqualTo(403);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ApiResponseUtil<String>> bodyCaptor = ArgumentCaptor.forClass(ApiResponseUtil.class);
        verify(objectMapper).writeValue(any(java.io.Writer.class), bodyCaptor.capture());
        assertThat(bodyCaptor.getValue().getData()).isEqualTo("MEMBER_BANNED");
    }

    @Test
    @DisplayName("BANNED가 아닌 다른 LoginFailureCode(예: MEMBER_PENDING)는 여전히 401")
    void unsuccessfulAuth_pending_stillReturns401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        loginFilter.unsuccessfulAuthentication(request, response,
                new NonMemberException("아직 처리 대기중인 회원입니다", LoginFailureCode.MEMBER_PENDING));

        assertThat(response.getStatus()).isEqualTo(401);
    }
}
