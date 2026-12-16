package com.yeogong.demo.security.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.ApiResponseUtil;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import com.yeogong.demo.util.jwt.TokenEnum;
import io.jsonwebtoken.Claims;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

@Slf4j
public class CustomLogOutHandler implements LogoutSuccessHandler {
    private final JwtUtility jwtUtility;
    private final RedisUserInfoService redisUserInfoService;
    private final ObjectMapper objectMapper;
    private final DeviceTypeResolver deviceTypeResolver;
    private final RefreshCookieSupport refreshCookieSupport;

    public CustomLogOutHandler(JwtUtility jwtUtility, RedisUserInfoService redisUserInfoService, ObjectMapper objectMapper,
                                DeviceTypeResolver deviceTypeResolver, RefreshCookieSupport refreshCookieSupport) {
        this.jwtUtility = jwtUtility;
        this.redisUserInfoService = redisUserInfoService;
        this.objectMapper = objectMapper;
        this.deviceTypeResolver = deviceTypeResolver;
        this.refreshCookieSupport = refreshCookieSupport;
    }

    @Override
    public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        // multilogin 3번: 로그아웃은 access 토큰이 아니라 refresh 토큰을 입력으로 받는다 — 웹은 쿠키,
        // 앱(Android/iOS)은 body에서 읽는다(TokenController#refresh와 동일한 관례). 기기 구분이 더 이상
        // OS가 아니라 refresh 토큰 자체이므로, 그 토큰이 가리키는 세션 하나만 지워야 다른 기기의
        // 로그인 상태를 건드리지 않는다.
        DeviceType deviceType = deviceTypeResolver.resolve(request);
        String refreshToken = extractRefreshToken(request, deviceType);
        String rejectReason = rejectReason(refreshToken, deviceType);
        if (rejectReason != null) {
            // 세션을 못 지우고 끝나는 경로라 원인을 구분해 남긴다 — 토큰 값 자체는 찍지 않고 꼬리 일부만 남긴다.
            log.warn("로그아웃 실패({}) - deviceType={}, token={}",
                    rejectReason, deviceType, RedisUserInfoService.maskToken(refreshToken));
            sendResponse(response, HttpStatus.BAD_REQUEST, ApiResponseUtil.FailApiResponse("refresh 토큰이 없거나 유효하지 않습니다"));
            return;
        }
        Claims claims = jwtUtility.getClaims(refreshToken);
        Long memberId = claims.get("id", Long.class);
        // 세션 원소 자체에 fcm 토큰이 함께 저장되므로(SessionEntry), 세션을 지우면 그 기기에 등록된
        // fcm 토큰도 자동으로 함께 정리된다 — 별도로 FcmService를 호출할 필요가 없다
        // (docs/FCM_TOKEN_SESSION_DEV.md 참고).
        boolean removed = redisUserInfoService.logOutSession(memberId, refreshToken);
        refreshCookieSupport.clear(response);
        SecurityContextHolder.clearContext();
        log.info("로그아웃 처리 - memberId={}, deviceType={}, token={}, 세션 제거={}",
                memberId, deviceType, RedisUserInfoService.maskToken(refreshToken), removed);
        sendResponse(response, HttpStatus.OK, ApiResponseUtil.SuccessApiResponse("로그아웃 되었습니다", null));
    }

    /** 로그아웃을 진행할 수 없는 이유를 로그용 문구로 돌려준다. 진행해도 되면 null. */
    private String rejectReason(String refreshToken, DeviceType deviceType) {
        if (refreshToken == null) {
            // extractRefreshToken은 쿠키/body에 값이 없는 경우와 body를 읽지 못한 경우 모두 null을 준다.
            return deviceType == DeviceType.WEB
                    ? "토큰 없음 - refresh_token 쿠키가 요청에 실리지 않음"
                    : "토큰 없음 - body에 refreshToken이 없거나 body를 읽을 수 없음";
        }
        if (!jwtUtility.validToken(refreshToken)) {
            return "비정상 토큰 - 서명 불일치 또는 JWT 형식 오류";
        }
        if (!jwtUtility.isCategory(refreshToken, TokenEnum.REFRESH)) {
            return "refresh 토큰이 아님 - access 토큰 등 다른 종류의 토큰";
        }
        return null;
    }

    private String extractRefreshToken(HttpServletRequest request, DeviceType deviceType) {
        if (deviceType == DeviceType.WEB) {
            return refreshCookieSupport.read(request).orElse(null);
        }
        try (InputStream inputStream = request.getInputStream()) {
            Map<?, ?> data = objectMapper.readValue(inputStream, Map.class);
            Object refreshToken = data.get("refreshToken");
            return refreshToken instanceof String value ? value : null;
        } catch (IOException e) {
            return null;
        }
    }

    private void sendResponse(HttpServletResponse response, HttpStatus status, ApiResponseUtil<?> body) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), body);
    }
}
