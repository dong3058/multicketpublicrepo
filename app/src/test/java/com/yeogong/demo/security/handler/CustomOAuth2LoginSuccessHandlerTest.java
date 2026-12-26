package com.yeogong.demo.security.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomOAuth2User;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 소셜 로그인(브라우저 리다이렉트) 성공 처리 — 리다이렉트 URL에 access 토큰을 싣지 않고,
 * refresh 쿠키만 심은 뒤 {@code oauth2.redirect-url} 그대로 리다이렉트한다. 프론트는 도착 페이지에서
 * refresh 엔드포인트를 호출해 access를 받아간다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomOAuth2LoginSuccessHandlerTest {

    private static final Long MEMBER_ID = 7L;
    private static final String REDIRECT_URL = "https://front.example.com/oauth/callback";
    private static final String REFRESH_TOKEN = "refresh-1";

    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private ObjectMapper objectMapper;
    @Mock private MemberAdvanceRepository memberRepository;
    @Mock private OAuth2AuthorizedClientService oAuth2AuthorizedClientService;
    @Mock private RefreshCookieSupport refreshCookieSupport;

    private CustomOAuth2LoginSuccessHandler handler;

    @BeforeEach
    void setUp() {
        handler = new CustomOAuth2LoginSuccessHandler(jwtUtility, redisUserInfoService, objectMapper,
                memberRepository, oAuth2AuthorizedClientService, REDIRECT_URL, refreshCookieSupport);
    }

    private Authentication authentication() throws Exception {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        CustomOAuth2User principal = mock(CustomOAuth2User.class);
        when(principal.getId()).thenReturn(MEMBER_ID);
        when(principal.getMember()).thenReturn(member);
        when(principal.getEmail()).thenReturn("social@yeogong.com");
        when(objectMapper.writeValueAsString(member)).thenReturn("{}");
        when(jwtUtility.genRefreshToken(MEMBER_ID)).thenReturn(REFRESH_TOKEN);

        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(principal);
        return authentication;
    }

    @Test
    @DisplayName("리다이렉트 주소는 설정값 그대로이고 token 쿼리스트링이 붙지 않는다")
    void redirectsToRedirectUrl_withoutTokenQuery() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, authentication());

        assertThat(response.getRedirectedUrl()).isEqualTo(REDIRECT_URL);
        assertThat(response.getRedirectedUrl()).doesNotContain("?").doesNotContain("token=");
    }

    @Test
    @DisplayName("access 토큰은 만들지 않고, refresh 쿠키를 심은 뒤 리다이렉트한다")
    void attachesRefreshCookie_andDoesNotGenerateAccessToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = mock(MockHttpServletResponse.class);

        handler.onAuthenticationSuccess(request, response, authentication());

        verify(jwtUtility, never()).genAccessToken(any());
        InOrder order = inOrder(refreshCookieSupport, response);
        order.verify(refreshCookieSupport).attach(response, REFRESH_TOKEN);
        order.verify(response).sendRedirect(REDIRECT_URL);
    }

    @Test
    @DisplayName("refresh 토큰으로 로그인 세션을 저장하고 마지막 로그인 시각을 갱신한다")
    void storesSession_withRefreshToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, authentication());

        verify(redisUserInfoService).setLoginUserInfo(eq(MEMBER_ID), eq("{}"), eq(REFRESH_TOKEN));
        verify(memberRepository).updateLastLoginAt(MEMBER_ID);
        assertThat(response.getStatus()).isEqualTo(302);
    }

    @Test
    @DisplayName("provider 토큰은 저장할 때 쓰인 키(회원 id)로 조회한다 — 고정 문자열로 조회하면 토큰을 찾지 못한다")
    void loadsAuthorizedClient_byMemberIdKey() throws Exception {
        Member member = Member.builder().email("social@yeogong.com").loginType(LoginType.GOOGLE)
                .memberType(MemberType.AUDIENCE).memberStatus(MemberStatus.COMPLETE).build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        CustomOAuth2User principal = CustomOAuth2User.builder()
                .id(MEMBER_ID).member(member).email(member.getEmail()).build();
        when(objectMapper.writeValueAsString(member)).thenReturn("{}");
        when(jwtUtility.genRefreshToken(MEMBER_ID)).thenReturn(REFRESH_TOKEN);

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), new MockHttpServletResponse(),
                new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "google"));

        verify(oAuth2AuthorizedClientService).loadAuthorizedClient("google", String.valueOf(MEMBER_ID));
    }
}
