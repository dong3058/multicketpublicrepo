package com.yeogong.demo.config.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.util.RestrictedResourceRetriever;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.filter.JwtAuthFilter;
import com.yeogong.demo.security.filter.LoginFilter;
import com.yeogong.demo.security.filter.MaintenanceFilter;
import com.yeogong.demo.security.filter.RateLimitFilter;
import com.yeogong.demo.security.handler.CustomAccessDeniedHandler;
import com.yeogong.demo.security.handler.CustomLogOutHandler;
import com.yeogong.demo.security.handler.CustomOAuth2LoginFailer;
import com.yeogong.demo.security.handler.CustomOAuth2LoginSuccessHandler;
import com.yeogong.demo.security.service.AppleClientSecretGenerator;
import com.yeogong.demo.security.service.CustomOAuth2Service;
import com.yeogong.demo.security.service.CustomOidcOAuth2Service;
import com.yeogong.demo.security.service.CustomUserDetailService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import jakarta.servlet.http.HttpServletRequest;

import java.util.LinkedHashMap;
import java.util.Map;

@RequiredArgsConstructor
@Configuration
public class SecurityConfig {

    private final MemberAdvanceRepository memberAdvanceRepository;
    private final MemberPort memberPort;
    private final ObjectMapper objectMapper;
    private final RedisUserInfoService redisUserInfoService;
    private final JwtUtility jwtUtility;
    private final WebConfig webConfig;
    private final MailService mailService;
    private final ProxyManager<String> bucket4jProxyManager;
    private final ClientRegistrationRepository clientRegistrationRepository;
    // task.md 8번(JWT access/refresh 핸들링 개편) — 웹/앱 분기, User-Agent 기반 OS 식별, refresh 쿠키를
    // LoginFilter/CustomOAuth2LoginSuccessHandler/CustomLogOutHandler가 공통으로 쓴다.
    private final DeviceTypeResolver deviceTypeResolver;
    private final RefreshCookieSupport refreshCookieSupport;

    // Spring Boot가 기본 자동구성하는 in-memory 구현(principal name 기준) — STATELESS 세션 정책과
    // 충돌하는 HttpSession 기반 저장소가 아니다. CustomOAuth2LoginSuccessHandler가 로그인 직후 같은
    // 요청 안에서 provider refresh_token을 읽어오는 데 쓴다(§Phase 2, docs/PLAN_OAUTH_REFRESH_TOKEN_UNLINK.md).
    private final OAuth2AuthorizedClientService oAuth2AuthorizedClientService;
    private final MaintenanceCacheService maintenanceCacheService;

    @Value("${oauth2.redirect-url}")
    private String oauth2RedirectUrl;

    // TODO: 애플 개발자 콘솔에서 Sign in with Apple 키 발급 후 채워야 하는 값들 — 값 발급 전까지는
    // 애플 브라우저 리다이렉트 로그인 호출 시 AppleClientSecretGenerator가 예외를 던진다.
    @Value("${apple.team-id:}")
    private String appleTeamId;

    // 서버 리다이렉트(spring oauth2 client 일괄처리) 로직용 Services ID — registration.apple.client-id와 동일 값.
    // 클라이언트 SDK 방식의 Bundle ID(apple.bundle-id, AppleIdentityTokenVerifier에서 사용)와는 다른 값이다.
    @Value("${apple.service-id:}")
    private String appleServiceId;

    @Value("${apple.key-id:}")
    private String appleKeyId;

    @Value("${apple.private-key:}")
    private String applePrivateKey;

    // 클라이언트 SDK 방식(앱)에서 authorizationCode를 서버가 교환할 때 쓰는 Bundle ID — Apple 규칙상
    // 네이티브 앱에서 발급된 code는 client_secret JWT의 sub도 Services ID가 아니라 Bundle ID여야 한다
    // (appleAppClientSecretGenerator 참고, AppleIdentityTokenVerifier가 쓰는 값과 동일).
    @Value("${apple.bundle-id:}")
    private String appleBundleId;

    // 1.0.0 기준(API 버저닝) — 아래 경로들은 실제로 /api/v1 하위로 서빙된다(ApiVersionPathConfig).
    // portone-webhook/webhooks/r2/object-event만 예외(외부 벤더 콜백 URL, 버저닝 대상 아님).
    private static final String[] freePath = {
            "/swagger-ui/**",
            "/v3/api-docs/**",
            "/portone-webhook",   // PortOne 서버에서 호출 — JWT 인증 불필요
            "/api/v1/settlement-test/**",   // 정산 지급요청 연동 테스트 — settlement.test-endpoint-enabled=true일 때만 컨트롤러가 등록됨(SettlementTransferTestController). 테스트 후 코드에서 제거
            "/webhooks/r2/object-event",   // Cloudflare R2 이벤트 중계 Worker에서 호출 — JWT 대신 X-Webhook-Secret 헤더로 검증(R2WebhookController)
            "/p/*",   // 공연 공유 카드(ShareController) — 메신저 링크 미리보기 크롤러·앱 딥링크 랜딩이 호출, JWT 인증 불필요.
                      // /api/v1 버저닝 대상에서도 제외됨(ApiVersionPathConfig). JwtAuthPathPolicy.FREE_PASS_PATH와 함께 맞춘다.
            "/api/v1/keyword/**",
            "/api/v1/mail/**",
            "/api/v1/member/logout",    // JwtAuthPathPolicy.FREE_PASS_PATH에는 있었지만 여기 빠져 있던 경로 —
                                  // 정상적인 POST 요청은 LogoutFilter가 인가 필터보다 먼저 가로채 처리하므로
                                  // 평소엔 이 규칙까지 오지 않지만, LogoutFilter가 매칭하지 않는 다른
                                  // HTTP 메서드로 호출되면 이 필터 단계까지 내려온다 — 그때 여기 없으면
                                  // JwtAuthFilter는 이미 shouldNotFilter로 건너뛴 뒤라 SecurityContext가
                                  // 비어 있는 채로 anyRequest().authenticated()에 막혀 인증 오류처럼
                                  // 보인다(task.md 1번 — free pass인데 다른 게이트에 걸리는 케이스)
            "/api/v1/member/request/signUp",
            "/api/v1/member/password/reset",
            "/api/v1/member/oauth2/login", // 클라이언트 SDK 토큰 기반 소셜 로그인 — 로그인 전 호출이므로 JWT 인증 불필요
            "/api/v1/member/token/refresh", // access 만료 후 refresh로 재발급받는 경로 — 만료된 access밖에 없는 상태에서 호출되므로 인가 레벨에서도 permitAll 필요(JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유)
            "/api/v1/logs/**",      // 클릭 로그 — 비로그인 사용자도 전송 가능
            "/api/v1/performances",                   // 공연 목록 조회 — 비로그인 접근 가능
            "/api/v1/performances/autoComplete/**",   // 공연 자동완성 — 비로그인 접근 가능
            "/api/v1/performances/recommend",         // 추천 공연 조회 — 비로그인도 접근 가능(task.md 2번). 비로그인은
                                                     // 서울/연극/공연 시작일 오름차순 3건 고정 기본 추천을 받는다
            "/api/v1/performances/imminent",          // 공연임박 목록 — 완전 공개, region/genre 제한 없이
                                                     // 시작일 D-7 이내 전체 대상(task.md 7·8번)
            "/api/v1/performances/*",                 // 공연 상세 조회(ID) — 비로그인 접근 가능
            "/api/v1/performances/main-banner",       // 메인 배너 공연 목록 — 회원과 무관한 공용 목록이라 비로그인 접근 가능(JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유)
            "/api/v1/overseas/performances",           // 해외 공연 목록 조회 — 비로그인 접근 가능.
                                                     // 상세 조회(/api/v1/overseas/performances/{id})는 상세
                                                     // 화면 자체가 없어지며 삭제됨(task.md 5-1) — 그래서
                                                     // 여기도 목록 경로 하나만 남기고, "/*"로 넓게 열어두던
                                                     // 예전 permitAll(task.md 1번에서 좁혔던 것)을 함께 없앴다.
            "/api/v1/festivals",                           // 연극제·축제 탭 목록 — 회원과 무관한 공용 목록(JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유)
            "/api/v1/festivals/*/performances",            // 축제 카드 안 공연 목록 — 위와 같은 이유
            "/api/v1/notice/urgent",                       // 앱 업데이트/서버 장애 긴급 공지 폴링 — JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유
            "/api/v1/notice/list",                         // 일반 화면 공지사항 목록 조회 — /api/v1/performances와 같은 이유로 비로그인 접근 가능(task.md 공지 관련 추가 지시 6번)
            "/api/v1/notice/refund-policy",                // 환불 비율 정책 조회 — 특정 회원과 무관한 정적 정책 조회라 비로그인 접근 가능(task.md 3번)
            "/api/v1/app-version/current",                 // 현재 앱 버전 조회 — 위 /api/v1/notice/urgent와 같은 이유로 비로그인 접근 가능해야 함(task.md 6번)
            "/api/v1/fcm/token/valid",                 // fcm 토큰 유효성 확인 — JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유(특정 회원과 무관한 조회)
            "/api/v1/banner",                              // 홈 배너 목록 조회 — JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유
            "/api/v1/consent-document"                     // 약관 본문 조회 — 회원가입 전에도 호출돼야 하므로 permitAll 필요(JwtAuthPathPolicy.FREE_PASS_PATH와 동일 이유)
    };

    // v2 엔드포인트(api-versioning 스킬 참고)도 v1과 같은 권한 체크를 받아야 한다.
    private final String [] creatorPath={"/api/v1/creator/**", "/api/v2/creator/**"};

    private static final String[] adminPath = {"/api/v1/admin/**", "/api/v2/admin/**"};

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** 브라우저 리다이렉트(spring oauth2 client 일괄처리)용 — client_secret JWT의 sub = Services ID. */
    @Bean
    public AppleClientSecretGenerator appleClientSecretGenerator() {
        return new AppleClientSecretGenerator(appleTeamId, appleServiceId, appleKeyId, applePrivateKey);
    }

    /**
     * 앱 SDK 방식(task.md 4번) — 네이티브 앱이 발급한 authorizationCode를 서버가 교환할 때 쓴다.
     * sub = Bundle ID로, 위 {@link #appleClientSecretGenerator()}(Services ID)와 sub만 다르다.
     */
    @Bean
    public AppleClientSecretGenerator appleAppClientSecretGenerator() {
        return new AppleClientSecretGenerator(appleTeamId, appleBundleId, appleKeyId, applePrivateKey);
    }

    /**
     * management.server.port(9091)는 메인과 분리된 별도 child ApplicationContext(별도 Tomcat·
     * DispatcherServlet)로 뜬다. 이 child context에는 SecurityFilterChain 빈이 따로 없으면
     * DelegatingFilterProxy가 부모(메인) 컨텍스트의 springSecurityFilterChain으로 폴백해버려서, 액추에이터
     * 요청도 아래 메인 체인(JwtAuthFilter 포함)에 막혀버린다(9091에서 JwtAuthFilter의 "토큰이 없거나
     * 유효하지 않는 토큰입니다" 400이 그대로 나는 걸로 확인됨). 공식 문서가 권장하는 방식대로
     * EndpointRequest.toAnyEndpoint()로 매칭되는 체인을 더 높은 우선순위(@Order)로 하나 더 등록해
     * 액추에이터로 바인딩된 요청만 이 체인으로 먼저 빠지게 한다 — securityMatcher가 요청이 바인딩된
     * ApplicationContext까지 확인하므로, 메인 컨텍스트에 정의돼 있어도 9091 요청에만 적용된다.
     */
    @Bean
    @Order(0)
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity security) throws Exception {
        security.securityMatcher(EndpointRequest.toAnyEndpoint());
        security.csrf(csrf -> csrf.disable());
        security.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return security.build();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity security) throws Exception {
        security.formLogin(login -> login.disable());
        security.httpBasic(httpBasic -> httpBasic.disable());
        security.csrf(csrf -> csrf.disable());
        security.cors(cors -> cors.configurationSource(webConfig.corsConfigurationSource()));
        security.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        security.addFilterBefore(
                new LoginFilter(authenticationManager(), objectMapper, jwtUtility, redisUserInfoService, memberAdvanceRepository,
                        deviceTypeResolver, refreshCookieSupport),
                UsernamePasswordAuthenticationFilter.class);

        // 점검(Maintenance) 차단은 인증/로그인보다도 먼저 걸러야 한다 — 점검 중에는 로그인 시도조차
        // 의미가 없고(관리자/로그인 경로 자체는 MaintenanceFilter 내부에서 예외 처리), 최대한 앞단에서
        // 짧게 끝내야 뒤쪽 필터(JWT 검증, rate limit 등)가 불필요하게 도는 것도 막는다. LoginFilter가
        // 이미 "UsernamePasswordAuthenticationFilter 앞"에 등록돼 있으므로, 같은 앵커에 또 등록해
        // 순서가 모호해지는 것을 피하려고 LoginFilter를 앵커로 그 앞에 끼워 넣는다.
        security.addFilterBefore(
                new MaintenanceFilter(maintenanceCacheService, deviceTypeResolver, objectMapper),
                LoginFilter.class);

        security.addFilterAfter(
                new JwtAuthFilter(redisUserInfoService, jwtUtility, memberAdvanceRepository, objectMapper),
                UsernamePasswordAuthenticationFilter.class);

        // JwtAuthFilter 뒤에 배치 — SecurityContext에 인증 정보가 채워진 뒤라야
        // 회원 ID 기준으로 rate limit 키를 뽑을 수 있다.
        security.addFilterAfter(
                new RateLimitFilter(bucket4jProxyManager, objectMapper),
                JwtAuthFilter.class);

        security.logout(logout -> logout.logoutUrl("/api/v1/member/logout")
                .invalidateHttpSession(true)
                .logoutSuccessHandler(new CustomLogOutHandler(jwtUtility, redisUserInfoService, objectMapper,
                        deviceTypeResolver, refreshCookieSupport)));

        RestClientAuthorizationCodeTokenResponseClient tokenResponseClient =
                new RestClientAuthorizationCodeTokenResponseClient();
        // apple 등록만 토큰 교환 직전에 client_secret을 즉석 생성한 JWT로 갈아끼운다 — 나머지 provider는 영향 없음.
        // setParametersConverter가 넘긴 값은 default 파라미터 위에 putAll(같은 키는 덮어씀)되므로,
        // apple이 아닌 registration에는 null을 반환해 원래 파라미터를 그대로 둔다.
        tokenResponseClient.setParametersConverter(grantRequest -> {
            if (!"apple".equals(grantRequest.getClientRegistration().getRegistrationId())) {
                return null;
            }
            MultiValueMap<String, String> override = new LinkedMultiValueMap<>();
            override.add("client_secret", appleClientSecretGenerator().generate());
            return override;
        });

        security.oauth2Login(oauth2 -> oauth2
                .authorizationEndpoint(authorization -> authorization
                        .authorizationRequestResolver(providerAwareAuthorizationRequestResolver()))
                .tokenEndpoint(token -> token.accessTokenResponseClient(tokenResponseClient))
                .userInfoEndpoint(userinfo -> userinfo
                        .userService(new CustomOAuth2Service(memberPort, mailService))
                        // 애플은 REST userinfo 엔드포인트가 없는 OIDC provider라 userService가 아니라
                        // oidcUserService 쪽으로 라우팅된다(scope에 openid를 넣지 않은 google/kakao/naver는 영향 없음).
                        .oidcUserService(new CustomOidcOAuth2Service(memberPort, mailService)))
                .successHandler(new CustomOAuth2LoginSuccessHandler(
                        jwtUtility, redisUserInfoService, objectMapper, memberAdvanceRepository,
                        oAuth2AuthorizedClientService, oauth2RedirectUrl, refreshCookieSupport))
                .failureHandler(new CustomOAuth2LoginFailer(objectMapper)));

        security.exceptionHandling(exception -> exception
                .accessDeniedHandler(new CustomAccessDeniedHandler(objectMapper)));

        security.authorizeHttpRequests(auth ->
                auth.requestMatchers(freePath).permitAll()
                        .requestMatchers(creatorPath).hasAnyAuthority(MemberType.CREATOR.name(),MemberType.MASTER.name())
                        .requestMatchers(adminPath).hasAnyAuthority(MemberType.MASTER.name())
                        .anyRequest().authenticated());

        return security.build();
    }

    // apple/google 인가 요청(/oauth2/authorization/{registrationId})에만 provider별 추가 파라미터를
    // 끼워 넣는다. kakao/naver는 손대지 않고 그대로 통과시킨다.
    //  - apple: response_mode=form_post — apple registration의 scope에는 email이 들어있는데, Apple은
    //    email/name 스코프를 요청하면 콜백을 쿼리스트링이 아니라 POST form으로만 보내겠다는
    //    response_mode=form_post가 없으면 /auth/authorize 단계에서 invalid_request로 거부한다.
    //    response_mode=form_post로 오는 콜백은 POST로 들어오는데, HttpServletRequest#getParameter는
    //    application/x-www-form-urlencoded POST 바디도 쿼리파라미터와 동일하게 읽으므로
    //    OAuth2LoginAuthenticationFilter(대상 "/login/oauth2/code/*", HTTP 메서드 제한 없음)가 별도
    //    코드 변경 없이 그대로 처리한다.
    //  - google: access_type=offline — 이게 없으면 구글은 애초에 refresh_token을 절대 내려주지 않는다.
    //    prompt=consent는 일부러 추가하지 않는다 — 매번 강제 재동의를 시키면 "재동의 없는 재로그인 시
    //    refresh_token 미포함"이 정상 시나리오라는 전제(task.md 1번, Member.updateProviderRefreshToken의
    //    조건부 갱신 근거)가 무의미해지고 UX만 나빠진다. access_type=offline만으로는 최초 동의 시점에만
    //    refresh_token을 받고 이후 재로그인에서는 못 받을 수 있는데, 그게 바로 조건부 갱신이 방어하는
    //    케이스다(docs/PLAN_OAUTH_REFRESH_TOKEN_UNLINK.md 설계 결정 요약 참고).
    // Spring Security의 기본 DefaultOAuth2AuthorizationRequestResolver는 이런 provider별 파라미터를
    // 붙여주지 않으므로 해당 registration의 응답에만 additionalParameters로 주입해 감싼다.
    private OAuth2AuthorizationRequestResolver providerAwareAuthorizationRequestResolver() {
        DefaultOAuth2AuthorizationRequestResolver defaultResolver =
                new DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository, "/api/v1/oauth2/authorization");

        return new OAuth2AuthorizationRequestResolver() {
            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
                return withProviderParameters(defaultResolver.resolve(request));
            }

            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
                return withProviderParameters(defaultResolver.resolve(request, clientRegistrationId));
            }

            private OAuth2AuthorizationRequest withProviderParameters(OAuth2AuthorizationRequest authorizationRequest) {
                if (authorizationRequest == null) {
                    return null;
                }
                String registrationId = (String) authorizationRequest.getAttribute(OAuth2ParameterNames.REGISTRATION_ID);
                Map<String, Object> extra = switch (registrationId == null ? "" : registrationId) {
                    case "apple" -> Map.of("response_mode", "form_post");
                    case "google" -> Map.of("access_type", "offline");
                    default -> null;
                };
                if (extra == null) {
                    return authorizationRequest;
                }
                Map<String, Object> additionalParameters = new LinkedHashMap<>(authorizationRequest.getAdditionalParameters());
                additionalParameters.putAll(extra);
                return OAuth2AuthorizationRequest.from(authorizationRequest)
                        .additionalParameters(additionalParameters)
                        .build();
            }
        };
    }

    @Bean
    public AuthenticationManager authenticationManager() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setPasswordEncoder(passwordEncoder());
        provider.setUserDetailsService(new CustomUserDetailService(memberPort,mailService,redisUserInfoService));
        return new ProviderManager(provider);
    }
}
