package com.yeogong.demo.security.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomOAuth2User;
import com.yeogong.demo.util.ApiResponseUtil;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;

import java.io.IOException;

@Slf4j
public class CustomOAuth2LoginSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final JwtUtility jwtUtility;
    private final RedisUserInfoService redisUserInfoService;
    private final ObjectMapper objectMapper;
    private final MemberAdvanceRepository memberRepository;
    private final OAuth2AuthorizedClientService oAuth2AuthorizedClientService;
    private final String redirectUrl;
    private final RefreshCookieSupport refreshCookieSupport;

    public CustomOAuth2LoginSuccessHandler(JwtUtility jwtUtility,
                                           RedisUserInfoService redisUserInfoService,
                                           ObjectMapper objectMapper,
                                           MemberAdvanceRepository memberRepository,
                                           OAuth2AuthorizedClientService oAuth2AuthorizedClientService,
                                           String redirectUrl,
                                           RefreshCookieSupport refreshCookieSupport) {
        this.jwtUtility = jwtUtility;
        this.redisUserInfoService = redisUserInfoService;
        this.objectMapper = objectMapper;
        this.memberRepository = memberRepository;
        this.oAuth2AuthorizedClientService = oAuth2AuthorizedClientService;
        this.redirectUrl = redirectUrl;
        this.refreshCookieSupport = refreshCookieSupport;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        try {
            CustomOAuth2User customOAuth2User = (CustomOAuth2User) authentication.getPrincipal();

            String refreshToken = jwtUtility.genRefreshToken(customOAuth2User.getId());
            // JwtAuthFilter.getMemberInfo()가 이 캐시를 Member.class로 역직렬화하므로 Member 엔티티 원본을 캐싱한다.
            String member = objectMapper.writeValueAsString(customOAuth2User.getMember());

            memberRepository.updateLastLoginAt(customOAuth2User.getMember().getId());
            redisUserInfoService.setLoginUserInfo(customOAuth2User.getId(), member, refreshToken);
            captureProviderRefreshToken(authentication, customOAuth2User.getMember().getId());

            // 항상 브라우저 전체 페이지 리다이렉트 경로라 refresh는 무조건 쿠키로 내려준다 — 응답 body를
            // 클라이언트가 읽을 방법이 없어 델리버리 방식은 고정이다(웹/앱 분기 자체가 필요 없다).
            // 리다이렉트 URL에는 access를 싣지 않는다 — 쿼리스트링은 브라우저 히스토리·Referer·서버 로그에
            // 그대로 남는다. 이 리다이렉트는 refresh 쿠키를 심는 용도로만 쓰고, 프론트는 도착 페이지에서
            // POST /api/v1/member/token/refresh(쿠키 자동 전송)로 access를 Authorization 응답 헤더로 받아간다.
            refreshCookieSupport.attach(response, refreshToken);
            response.sendRedirect(redirectUrl);
            log.info("{} 유저에 대한 로그인이 정상적으로 되었습니다", customOAuth2User.getEmail());
        } catch (Exception e) {
            log.error("oauth2 로그인 성공 처리 중 오류: {}", e.getMessage());
            sendErrorResponse(response, HttpStatus.BAD_REQUEST, e.getMessage());
            /**
             * 에러발생시 전달 경로
             *
             * */
        }
    }

    /**
     * Spring Security가 authorization_code → token 교환 시 받은 {@link OAuth2AuthorizedClient}에서
     * provider refresh_token을 꺼내 조건부로 저장한다(task.md 1번). google/kakao/naver/apple(OIDC 포함)
     * 전부 이 한 곳을 공유한다 — {@code SecurityConfig}가 {@code authorizedClientRepository(...)}를
     * 커스터마이즈하지 않아 Spring Boot 기본값(principal name 기준 in-memory
     * {@code OAuth2AuthorizedClientService})이 쓰이므로, 같은 요청 안에서 방금 저장된 값을 그대로
     * 읽을 수 있다. refresh_token이 없으면(재동의 없는 재로그인 등) 아무 것도 하지 않는다 —
     * {@code Member.updateProviderRefreshToken}이 null/blank를 무시하므로 이중 방어다.
     */
    private void captureProviderRefreshToken(Authentication authentication, Long memberId) {
        if (!(authentication instanceof OAuth2AuthenticationToken oauth2Token)) {
            return;
        }
        OAuth2AuthorizedClient authorizedClient = oAuth2AuthorizedClientService.loadAuthorizedClient(
                oauth2Token.getAuthorizedClientRegistrationId(), oauth2Token.getName());
        if (authorizedClient == null || authorizedClient.getRefreshToken() == null) {
            return;
        }
        memberRepository.updateProviderRefreshToken(memberId, authorizedClient.getRefreshToken().getTokenValue());
    }

    private void sendErrorResponse(HttpServletResponse response, HttpStatus httpStatus, String message)
            throws IOException {
        response.setStatus(httpStatus.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ApiResponseUtil.FailApiResponse(message));
    }
}
