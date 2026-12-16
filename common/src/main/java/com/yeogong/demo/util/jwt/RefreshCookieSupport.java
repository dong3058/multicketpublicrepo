package com.yeogong.demo.util.jwt;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

/**
 * 웹 클라이언트의 refresh 토큰 전송 방식(task.md 8번 — "웹: refresh는 cookie로 담아서 전송")을
 * 한 곳에 모은다. 앱은 refresh를 body로 주고받으므로 이 클래스를 거치지 않는다(호출부에서
 * {@code DeviceTypeResolver}로 분기).
 *
 * <p>{@code jakarta.servlet.http.Cookie}는 SameSite 속성을 직접 지원하지 않아 Spring의
 * {@link ResponseCookie}로 만들어 {@code Set-Cookie} 헤더에 직접 실어 보낸다.</p>
 */
@Component
public class RefreshCookieSupport {

    public static final String COOKIE_NAME = "refresh_token";
    private static final long MAX_AGE_SECONDS = Duration.ofDays(30).toSeconds();

    /**
     * 배포 환경(HTTPS, 프론트와 다른 도메인)에서는 true — Secure + SameSite=None이 맞다.
     * 로컬에서 프록시 없이 순수 HTTP로 직접 띄워 테스트할 때만 false로 내려서 SameSite=Lax로 낮춘다
     * (SameSite=None은 Secure 없이는 브라우저가 아예 저장을 거부하므로 둘을 같이 스위칭한다).
     */
    @Value("${cookie.secure:true}")
    private boolean secure;

    public void attach(HttpServletResponse response, String refreshToken) {
        response.addHeader(HttpHeaders.SET_COOKIE, build(refreshToken, MAX_AGE_SECONDS).toString());
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, build("", 0).toString());
    }

    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies)
                .filter(cookie -> COOKIE_NAME.equals(cookie.getName()))
                .map(Cookie::getValue)
                .filter(value -> !value.isBlank())
                .findFirst();
    }

    private ResponseCookie build(String value, long maxAgeSeconds) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite(secure ? "None" : "Lax")
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
