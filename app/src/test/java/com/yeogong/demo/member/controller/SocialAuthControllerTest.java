package com.yeogong.demo.member.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.GlobalExceptionHandler;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.member.service.SocialAuthService;
import com.yeogong.demo.member.service.SocialLoginMemberService;
import com.yeogong.demo.security.service.AppleIdentityTokenVerifier;
import com.yeogong.demo.security.service.AppleTokenExchangeClient;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.security.service.GoogleTokenExchangeClient;
import com.yeogong.demo.security.service.KakaoAppTokenVerifier;
import com.yeogong.demo.security.service.NaverTokenRefreshClient;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 앱 소셜 로그인의 토큰 검증 실패가 문서에 적힌 HTTP 상태로 응답되는지 실제 예외 처리기로 검증한다. */
@ExtendWith(MockitoExtension.class)
class SocialAuthControllerTest {

    @Mock private SocialLoginMemberService socialLoginMemberService;
    @Mock private JwtUtility jwtUtility;
    @Mock private MemberAuthStore memberAuthStore;
    @Mock private AppleIdentityTokenVerifier appleIdentityTokenVerifier;
    @Mock private GoogleTokenExchangeClient googleTokenExchangeClient;
    @Mock private AppleTokenExchangeClient appleTokenExchangeClient;
    @Mock private KakaoAppTokenVerifier kakaoAppTokenVerifier;
    @Mock private DeviceTypeResolver deviceTypeResolver;
    @Mock private RefreshCookieSupport refreshCookieSupport;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        SocialAuthService socialAuthService = new SocialAuthService(socialLoginMemberService, jwtUtility,
                memberAuthStore, new ObjectMapper(), appleIdentityTokenVerifier, googleTokenExchangeClient,
                appleTokenExchangeClient, kakaoAppTokenVerifier, new NaverTokenRefreshClient("our-id", "our-secret"));
        mockMvc = MockMvcBuilders
                .standaloneSetup(new SocialAuthController(socialAuthService, deviceTypeResolver, refreshCookieSupport))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("네이버 로그인에 providerRefreshToken이 없으면 400")
    void login_naverWithoutRefreshToken_returns400() throws Exception {
        mockMvc.perform(post("/member/oauth2/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"NAVER\",\"providerToken\":\"sdk-access\"}"))
                .andExpect(status().isBadRequest())
                // 요청 본문 파싱·필드 검증 실패로 난 400이 아니라 refresh_token 누락 때문인지 구분한다.
                .andExpect(result -> assertThat(result.getResolvedException())
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("providerRefreshToken"));

        verifyNoInteractions(socialLoginMemberService);
    }

    @Test
    @DisplayName("다른 앱에 발급된 카카오 토큰이면 404")
    void login_kakaoTokenOfOtherApp_returns404() throws Exception {
        doThrow(new NonMemberException("카카오 토큰 검증에 실패했습니다"))
                .when(kakaoAppTokenVerifier).verify("other-app-token");

        mockMvc.perform(post("/member/oauth2/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"KAKAO\",\"providerToken\":\"other-app-token\"}"))
                .andExpect(status().isNotFound());

        verifyNoInteractions(socialLoginMemberService);
    }
}
