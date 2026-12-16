package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * task.md 8번 — LoginFilter의 웹/앱 토큰 전송 분기(successfulAuthentication) 검증.
 * unsuccessfulAuthentication(로그인 실패) 쪽은 {@link LoginFilterLoginFailTest}가 이미 담당한다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LoginFilterLoginSuccessTest {

    private static final Long MEMBER_ID = 10L;

    @Mock private org.springframework.security.authentication.AuthenticationManager authenticationManager;
    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private MemberAdvanceRepository memberRepository;
    @Mock private DeviceTypeResolver deviceTypeResolver;
    @Mock private RefreshCookieSupport refreshCookieSupport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private LoginFilter loginFilter;

    @BeforeEach
    void setUp() {
        loginFilter = new LoginFilter(authenticationManager, objectMapper, jwtUtility,
                redisUserInfoService, memberRepository, deviceTypeResolver, refreshCookieSupport);
    }

    private Member member() {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        when(member.getEmail()).thenReturn("member@yeogong.com");
        when(member.getMemberType()).thenReturn(MemberType.AUDIENCE);
        return member;
    }

    private Authentication authResult(Member member) {
        CustomUserDetail detail = new CustomUserDetail(member);
        return new UsernamePasswordAuthenticationToken(detail, null, detail.getAuthorities());
    }

    @Test
    @DisplayName("웹 — access는 Authorization 헤더, refresh는 쿠키로 내려가고 body는 비어있다")
    void webDevice_setsHeaderAndCookie_emptyBody() throws Exception {
        when(deviceTypeResolver.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(DeviceType.WEB);
        when(jwtUtility.genAccessToken(MEMBER_ID)).thenReturn("access-1");
        when(jwtUtility.genRefreshToken(MEMBER_ID)).thenReturn("refresh-1");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        loginFilter.successfulAuthentication(request, response, null, authResult(member()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
        assertThat(response.getContentAsString()).isEmpty();
        verify(refreshCookieSupport).attach(response, "refresh-1");
        verify(redisUserInfoService).setLoginUserInfo(eq(MEMBER_ID), anyString(), eq("refresh-1"));
        verify(memberRepository).updateLastLoginAt(MEMBER_ID);
    }

    @Test
    @DisplayName("앱 — access·refresh 둘 다 JSON body로 내려가고 헤더/쿠키는 쓰지 않는다")
    void appDevice_returnsBothTokensInBody_noHeaderOrCookie() throws Exception {
        when(deviceTypeResolver.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(DeviceType.ANDROID);
        when(jwtUtility.genAccessToken(MEMBER_ID)).thenReturn("access-1");
        when(jwtUtility.genRefreshToken(MEMBER_ID)).thenReturn("refresh-1");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        loginFilter.successfulAuthentication(request, response, null, authResult(member()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(HttpHeaders.AUTHORIZATION)).isNull();
        assertThat(response.getContentAsString()).contains("access-1").contains("refresh-1");
        verify(refreshCookieSupport, never()).attach(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(redisUserInfoService).setLoginUserInfo(eq(MEMBER_ID), anyString(), eq("refresh-1"));
    }
}
