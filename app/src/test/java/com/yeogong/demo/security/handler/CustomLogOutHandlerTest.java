package com.yeogong.demo.security.handler;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import com.yeogong.demo.util.jwt.TokenEnum;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * multilogin 3번 — 로그아웃은 access 토큰이 아니라 refresh 토큰을 입력으로 받는다(웹은 쿠키, 앱은
 * body). 그 토큰이 가리키는 세션 하나만 회원의 FIFO 세션 리스트에서 지우므로({@link
 * RedisUserInfoService#logOutSession}), 다른 기기의 로그인 상태는 건드리지 않는다. FCM 토큰 정리는
 * 이제 별도 호출이 필요 없다 — 세션 원소 자체에 fcm 토큰이 함께 저장되므로(SessionEntry), 세션을
 * 지우는 것만으로 그 기기의 fcm 바인딩도 함께 정리된다(docs/FCM_TOKEN_SESSION_DEV.md 참고).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomLogOutHandlerTest {

    private static final String REFRESH_TOKEN = "refresh-token";
    private static final Long MEMBER_ID = 5L;

    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private DeviceTypeResolver deviceTypeResolver;
    @Mock private RefreshCookieSupport refreshCookieSupport;
    @Mock private Claims claims;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CustomLogOutHandler handler;
    private ListAppender<ILoggingEvent> logAppender;
    private Logger handlerLogger;

    @BeforeEach
    void setUp() {
        handlerLogger = (Logger) LoggerFactory.getLogger(CustomLogOutHandler.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        handlerLogger.addAppender(logAppender);
        handler = new CustomLogOutHandler(jwtUtility, redisUserInfoService, objectMapper, deviceTypeResolver, refreshCookieSupport);
        when(jwtUtility.validToken(REFRESH_TOKEN)).thenReturn(true);
        when(jwtUtility.isCategory(REFRESH_TOKEN, TokenEnum.REFRESH)).thenReturn(true);
        when(jwtUtility.getClaims(REFRESH_TOKEN)).thenReturn(claims);
        when(claims.get("id", Long.class)).thenReturn(MEMBER_ID);
    }

    @AfterEach
    void tearDown() {
        handlerLogger.detachAppender(logAppender);
    }

    private String failureLog() {
        return logAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .findFirst().orElse("");
    }

    @Test
    @DisplayName("웹 — refresh_token 쿠키가 없으면 400, 로그아웃 미수행")
    void web_noCookie_returns400() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.WEB);
        when(refreshCookieSupport.read(request)).thenReturn(Optional.empty());

        handler.onLogoutSuccess(request, response, null);

        assertThat(response.getStatus()).isEqualTo(400);
        verify(redisUserInfoService, never()).logOutSession(any(), any());
        assertThat(failureLog()).contains("토큰 없음").contains("쿠키");
    }

    @Test
    @DisplayName("서명/형식이 무효한 refresh 토큰이면 400, 로그아웃 미수행")
    void invalidToken_returns400() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.WEB);
        when(refreshCookieSupport.read(request)).thenReturn(Optional.of(REFRESH_TOKEN));
        when(jwtUtility.validToken(REFRESH_TOKEN)).thenReturn(false);

        handler.onLogoutSuccess(request, response, null);

        assertThat(response.getStatus()).isEqualTo(400);
        verify(redisUserInfoService, never()).logOutSession(any(), any());
        assertThat(failureLog()).contains("비정상 토큰");
    }

    @Test
    @DisplayName("access 토큰 등 refresh가 아닌 토큰이면 400, 로그에 refresh 토큰이 아님으로 구분해 남긴다")
    void notRefreshCategory_returns400() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.WEB);
        when(refreshCookieSupport.read(request)).thenReturn(Optional.of(REFRESH_TOKEN));
        when(jwtUtility.isCategory(REFRESH_TOKEN, TokenEnum.REFRESH)).thenReturn(false);

        handler.onLogoutSuccess(request, response, null);

        assertThat(response.getStatus()).isEqualTo(400);
        verify(redisUserInfoService, never()).logOutSession(any(), any());
        assertThat(failureLog()).contains("refresh 토큰이 아님");
    }

    @Test
    @DisplayName("앱 — body에 refreshToken이 없으면 400, 로그에 body 문제로 구분해 남긴다")
    void app_noRefreshTokenInBody_returns400() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent("{}".getBytes());
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.ANDROID);

        handler.onLogoutSuccess(request, response, null);

        assertThat(response.getStatus()).isEqualTo(400);
        verify(redisUserInfoService, never()).logOutSession(any(), any());
        assertThat(failureLog()).contains("토큰 없음").contains("body");
    }

    @Test
    @DisplayName("웹 — 쿠키에서 읽은 refresh 토큰의 세션만 지우고, 쿠키 클리어까지 수행한다")
    void web_success_logsOutSession_andClearsCookie() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.WEB);
        when(refreshCookieSupport.read(request)).thenReturn(Optional.of(REFRESH_TOKEN));

        handler.onLogoutSuccess(request, response, null);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(redisUserInfoService).logOutSession(MEMBER_ID, REFRESH_TOKEN);
        verify(refreshCookieSupport).clear(response);
    }

    @Test
    @DisplayName("앱 — body의 refreshToken이 가리키는 세션만 지운다")
    void app_success_readsRefreshTokenFromBody() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent(objectMapper.writeValueAsBytes(Map.of("refreshToken", REFRESH_TOKEN)));
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(deviceTypeResolver.resolve(request)).thenReturn(DeviceType.ANDROID);

        handler.onLogoutSuccess(request, response, null);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(redisUserInfoService).logOutSession(MEMBER_ID, REFRESH_TOKEN);
        verify(refreshCookieSupport, never()).read(any());
    }
}
