package com.yeogong.demo.member.controller;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.exception.RefreshTokenInvalidException;
import com.yeogong.demo.member.dto.TokenRefreshRequest;
import com.yeogong.demo.member.dto.TokenRefreshResponse;
import com.yeogong.demo.member.service.TokenRefreshService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.yeogong.demo.util.jwt.TokenEnum.TOKEN_PREFIX;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

/**
 * access 토큰 만료 시 재로그인 없이 refresh 토큰으로 access만 새로 받는 엔드포인트(task.md 8번).
 * {@code JwtAuthFilter}는 더 이상 만료된 access를 조용히 재발급해주지 않고 401만 돌려주므로,
 * 클라이언트는 401을 받으면 이 엔드포인트를 호출해야 한다. 로그인 전에 호출돼야 하는 경로라
 * {@code JwtAuthPathPolicy.FREE_PASS_PATH}에 등록돼 있다.
 */
@Tag(name = "Token", description = "access/refresh 토큰 재발급")
@RestController
@RequestMapping("/member/token")
@RequiredArgsConstructor
public class TokenController {

    private final TokenRefreshService tokenRefreshService;
    private final DeviceTypeResolver deviceTypeResolver;
    private final RefreshCookieSupport refreshCookieSupport;

    // security 어노테이션 미부여: 이 경로는 JwtAuthPathPolicy.FREE_PASS_PATH라 JwtAuthFilter(=bearerAuth
    // 스킴이 검증하는 access 토큰) 자체를 타지 않는다 — 만료된 access만 있는 상태에서 호출되는 게 정상
    // 시나리오이고, 실제 인증은 refresh 토큰(쿠키/body)으로 TokenRefreshService가 직접 검증한다. 예전에
    // bearerAuth를 걸어뒀던 건 실제 동작과 어긋난 표기였다 — 걷어내면서 jwtAuthErrorResponseCustomizer가
    // 자동으로 붙이던 400/403/428도 함께 빠진다(이 경로엔 애초에 해당 사항 없음).
    @Operation(summary = "access 토큰 재발급",
            description = "refresh 토큰으로 access 토큰만 새로 발급합니다(refresh 자체는 고정 — 회전하지 않습니다). " +
                    "웹/앱 여부는 User-Agent로 서버가 자동 판별합니다 — 웹은 refresh_token 쿠키에서 읽어 새 access를 " +
                    "Authorization 응답 헤더로 내려주고, 앱(Android/iOS)은 body의 refreshToken을 읽어 새 access를 " +
                    "body로 돌려줍니다. Authorization 헤더는 필요하지 않습니다(만료된 access만 있는 상태가 정상 " +
                    "호출 시나리오입니다) — 인증은 refresh 토큰(쿠키 또는 body)으로 이루어집니다.")
    @ApiResponse(responseCode = "200", description = "재발급 성공(앱만 body 있음)",
            content = @Content(schema = @Schema(implementation = TokenRefreshResponse.class)))
    @ApiResponse(responseCode = "401", description = "refresh 토큰이 무효/만료/로그아웃 상태 — 재로그인 필요")
    @PostMapping("/refresh")
    public ResponseEntity<TokenRefreshResponse> refresh(@RequestBody(required = false) TokenRefreshRequest body,
                                                          HttpServletRequest request,
                                                          HttpServletResponse response) {
        DeviceType deviceType = deviceTypeResolver.resolve(request);
        boolean isApp = deviceType != DeviceType.WEB;

        String refreshToken = isApp
                ? extractFromBody(body)
                : refreshCookieSupport.read(request)
                        .orElseThrow(() -> new RefreshTokenInvalidException("refresh_token 쿠키가 없습니다. 다시 로그인해주세요"));

        String newAccessToken = tokenRefreshService.reissueAccessToken(refreshToken);

        if (isApp) {
            return ResponseEntity.ok(new TokenRefreshResponse(newAccessToken));
        }
        response.setHeader(AUTHORIZATION, TOKEN_PREFIX.getValue() + newAccessToken);
        return ResponseEntity.ok().build();
    }

    private String extractFromBody(TokenRefreshRequest body) {
        if (body == null || body.refreshToken() == null || body.refreshToken().isBlank()) {
            throw new IllegalArgumentException("refreshToken이 필요합니다");
        }
        return body.refreshToken();
    }
}
