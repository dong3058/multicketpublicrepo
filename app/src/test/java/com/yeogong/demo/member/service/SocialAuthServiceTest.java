package com.yeogong.demo.member.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.SocialLoginRequest;
import com.yeogong.demo.member.dto.SocialLoginResponse;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.OAuth2Response;
import com.yeogong.demo.security.service.AppleIdentityTokenVerifier;
import com.yeogong.demo.security.service.AppleTokenExchangeClient;
import com.yeogong.demo.security.service.GoogleTokenExchangeClient;
import com.yeogong.demo.util.jwt.JwtUtility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link SocialAuthService#login}의 오케스트레이션을 검증한다 — provider 검증(외부 호출)을 먼저 끝낸 뒤
 * DB 구간을 {@link SocialLoginMemberService}에 위임하고, 그 결과로 JWT 발급·Redis 세션 캐싱을 하는지.
 * 카카오/네이버/구글은 userinfo 조회에 RestClient를 직접 생성해 단위 테스트로 막을 수 없으므로, 외부
 * 호출이 전부 주입된 빈(AppleTokenExchangeClient/AppleIdentityTokenVerifier)으로 이뤄지는 애플 경로로 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class SocialAuthServiceTest {

    @Mock private SocialLoginMemberService socialLoginMemberService;
    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private ObjectMapper objectMapper;
    @Mock private AppleIdentityTokenVerifier appleIdentityTokenVerifier;
    @Mock private GoogleTokenExchangeClient googleTokenExchangeClient;
    @Mock private AppleTokenExchangeClient appleTokenExchangeClient;

    private SocialAuthService socialAuthService;

    private static final Long MEMBER_ID = 1L;
    private static final String EMAIL = "apple@example.com";
    private static final String AUTH_CODE = "apple-authorization-code";

    @BeforeEach
    void setUp() {
        socialAuthService = new SocialAuthService(socialLoginMemberService, jwtUtility, redisUserInfoService,
                objectMapper, appleIdentityTokenVerifier, googleTokenExchangeClient, appleTokenExchangeClient);
    }

    @Test
    @DisplayName("provider 검증 → 회원 DB 처리 위임 → JWT 발급·세션 캐싱 순서로 진행하고, 교환으로 얻은 refresh_token을 저장 대상으로 넘긴다")
    void login_apple_verifiesProviderBeforeDbThenIssuesTokens() throws Exception {
        stubAppleProvider(EMAIL);
        Member member = buildMember();
        when(socialLoginMemberService.resolveAndRecordLogin(any(), eq("apple-refresh-token"))).thenReturn(member);
        when(jwtUtility.genAccessToken(MEMBER_ID)).thenReturn("access");
        when(jwtUtility.genRefreshToken(MEMBER_ID)).thenReturn("refresh");
        when(objectMapper.writeValueAsString(member)).thenReturn("{member}");

        SocialLoginResponse response = socialAuthService.login(new SocialLoginRequest(LoginType.APPLE, AUTH_CODE, null));

        InOrder inOrder = inOrder(appleTokenExchangeClient, appleIdentityTokenVerifier, socialLoginMemberService, redisUserInfoService);
        inOrder.verify(appleTokenExchangeClient).exchange(AUTH_CODE);
        inOrder.verify(appleIdentityTokenVerifier).verify("apple-id-token");
        inOrder.verify(socialLoginMemberService).resolveAndRecordLogin(any(), eq("apple-refresh-token"));
        inOrder.verify(redisUserInfoService).setLoginUserInfo(MEMBER_ID, "{member}", "refresh");

        ArgumentCaptor<OAuth2Response> profileCaptor = ArgumentCaptor.forClass(OAuth2Response.class);
        verify(socialLoginMemberService).resolveAndRecordLogin(profileCaptor.capture(), any());
        assertThat(profileCaptor.getValue().getEmail()).isEqualTo(EMAIL);
        assertThat(profileCaptor.getValue().getProviderId()).isEqualTo("apple-sub");
        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(response.refreshToken()).isEqualTo("refresh");
    }

    @Test
    @DisplayName("provider가 이메일을 주지 않으면 NonMemberException을 던지고 DB 구간·세션 캐싱까지 가지 않는다")
    void login_noEmail_throwsBeforeDb() {
        stubAppleProvider(null);

        assertThatThrownBy(() -> socialAuthService.login(new SocialLoginRequest(LoginType.APPLE, AUTH_CODE, null)))
                .isInstanceOf(NonMemberException.class);

        verifyNoInteractions(socialLoginMemberService, jwtUtility, redisUserInfoService);
    }

    @Test
    @DisplayName("provider 토큰 교환이 실패하면 DB 구간을 호출하지 않는다")
    void login_providerExchangeFails_doesNotTouchDb() {
        when(appleTokenExchangeClient.exchange(AUTH_CODE)).thenThrow(new NonMemberException("애플 토큰 교환 실패"));

        assertThatThrownBy(() -> socialAuthService.login(new SocialLoginRequest(LoginType.APPLE, AUTH_CODE, null)))
                .isInstanceOf(NonMemberException.class);

        verifyNoInteractions(socialLoginMemberService, redisUserInfoService);
        verify(appleIdentityTokenVerifier, never()).verify(anyString());
    }

    private void stubAppleProvider(String email) {
        when(appleTokenExchangeClient.exchange(AUTH_CODE)).thenReturn(
                new AppleTokenExchangeClient.AppleTokenResponse("apple-access-token", "apple-refresh-token", "apple-id-token"));
        Map<String, Object> claims = new HashMap<>();
        claims.put("sub", "apple-sub");
        claims.put("email", email);
        when(appleIdentityTokenVerifier.verify("apple-id-token")).thenReturn(claims);
    }

    private Member buildMember() {
        Member member = Member.builder()
                .email(EMAIL)
                .nickName("애플유저")
                .loginType(LoginType.APPLE)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        return member;
    }
}
