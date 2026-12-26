package com.yeogong.demo.security.service;

import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 브라우저 OAuth2 로그인에서 이메일은 같지만 제공자가 다른 계정을 거부할 때, 그 예외가 로그인 필터의
 * 실패 핸들러로 가는지 검증한다 — AuthenticationException 계열이 아니면 필터 밖으로 새어 500이 된다.
 */
@ExtendWith(MockitoExtension.class)
class OAuth2ProviderMismatchTest {

    private static final String EMAIL = "same@example.com";
    private static final String USER_INFO_URI = "https://provider.example/userinfo";
    private static final String CALLBACK_PATH = "/login/oauth2/code/google";

    @Mock private MemberPort memberPort;
    @Mock private MailService mailService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("구글 콜백 — 카카오로 가입된 이메일이면 예외가 새지 않고 실패 핸들러가 NonMemberException을 받는다")
    void oauth2Callback_otherProvider_reachesFailureHandler() throws Exception {
        when(memberPort.findByLoginTypeAndProviderId(LoginType.GOOGLE, "google-sub")).thenReturn(Optional.empty());
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member(LoginType.KAKAO)));
        ClientRegistration google = registration("google").userInfoUri(USER_INFO_URI)
                .userNameAttributeName("sub").scope("email").build();

        AtomicReference<AuthenticationException> failure = new AtomicReference<>();
        OAuth2LoginAuthenticationFilter filter = loginFilter(google, serviceReturningGoogleUser());
        filter.setAuthenticationFailureHandler((req, res, e) -> {
            failure.set(e);
            res.setStatus(401);
        });
        MockHttpServletRequest request = callbackRequest(google);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(failure.get()).isInstanceOf(NonMemberException.class).hasMessageContaining("다른 소셜 로그인");
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(chain.getRequest()).isNull();
        verify(memberPort, never()).saveMember(any());
    }

    @Test
    @DisplayName("애플(OIDC) — 구글로 가입된 이메일이면 AuthenticationException 계열인 NonMemberException으로 거부한다")
    void oidcLoadUser_otherProvider_throwsAuthenticationException() {
        when(memberPort.findByLoginTypeAndProviderId(LoginType.APPLE, "apple-sub")).thenReturn(Optional.empty());
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member(LoginType.GOOGLE)));
        Instant now = Instant.now();
        OidcIdToken idToken = new OidcIdToken("id-token", now, now.plusSeconds(60),
                Map.of("sub", "apple-sub", "email", EMAIL));
        OAuth2AccessToken accessToken = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER, "access", now, now.plusSeconds(60));
        OidcUserRequest userRequest = new OidcUserRequest(registration("apple").scope("openid").build(), accessToken, idToken);
        CustomOidcOAuth2Service service = new CustomOidcOAuth2Service(memberPort, mailService);

        assertThatThrownBy(() -> service.loadUser(userRequest))
                .isInstanceOf(AuthenticationException.class)
                .isInstanceOf(NonMemberException.class)
                .hasMessageContaining("다른 소셜 로그인");
        verify(memberPort, never()).saveMember(any());
    }

    private CustomOAuth2Service serviceReturningGoogleUser() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer.bindTo(restTemplate).build()
                .expect(requestTo(USER_INFO_URI))
                .andRespond(withSuccess("{\"sub\":\"google-sub\",\"email\":\"" + EMAIL + "\",\"name\":\"nick\"}",
                        MediaType.APPLICATION_JSON));
        CustomOAuth2Service service = new CustomOAuth2Service(memberPort, mailService);
        service.setRestOperations(restTemplate);
        return service;
    }

    private OAuth2LoginAuthenticationFilter loginFilter(ClientRegistration registration, CustomOAuth2Service userService) {
        InMemoryClientRegistrationRepository registrations = new InMemoryClientRegistrationRepository(registration);
        OAuth2LoginAuthenticationProvider provider = new OAuth2LoginAuthenticationProvider(
                grantRequest -> OAuth2AccessTokenResponse.withToken("access")
                        .tokenType(OAuth2AccessToken.TokenType.BEARER).expiresIn(60).build(),
                userService);
        OAuth2LoginAuthenticationFilter filter = new OAuth2LoginAuthenticationFilter(
                registrations, new InMemoryOAuth2AuthorizedClientService(registrations));
        filter.setAuthenticationManager(new ProviderManager(provider));
        return filter;
    }

    /** 로그인 시작 때 세션에 저장된 인가 요청과 짝이 맞는 provider 콜백 요청. */
    private MockHttpServletRequest callbackRequest(ClientRegistration registration) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", CALLBACK_PATH);
        request.setServletPath(CALLBACK_PATH);
        OAuth2AuthorizationRequest authorizationRequest = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://provider.example/authorize")
                .clientId("client-id")
                .redirectUri("http://localhost" + CALLBACK_PATH)
                .state("state")
                .attributes(Map.of("registration_id", registration.getRegistrationId()))
                .build();
        new HttpSessionOAuth2AuthorizationRequestRepository()
                .saveAuthorizationRequest(authorizationRequest, request, new MockHttpServletResponse());
        request.setParameter("code", "code");
        request.setParameter("state", "state");
        return request;
    }

    private ClientRegistration.Builder registration(String registrationId) {
        return ClientRegistration.withRegistrationId(registrationId)
                .clientId("client-id")
                .clientSecret("client-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost/login/oauth2/code/" + registrationId)
                .authorizationUri("https://provider.example/authorize")
                .tokenUri("https://provider.example/token");
    }

    private Member member(LoginType loginType) {
        return Member.builder().email(EMAIL).nickName("기존회원").loginType(loginType)
                .memberType(MemberType.AUDIENCE).memberStatus(MemberStatus.COMPLETE).build();
    }
}
