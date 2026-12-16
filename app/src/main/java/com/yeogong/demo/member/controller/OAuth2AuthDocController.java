package com.yeogong.demo.member.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * OAuth2 로그인 진입은 Spring Security의 OAuth2AuthorizationRequestRedirectFilter가
 * 컨트롤러 도달 전에 요청을 가로채 처리한다({@link com.yeogong.demo.config.web.SecurityConfig} 참고).
 * 이 컨트롤러의 메서드는 실행되지 않으며, Swagger 문서 노출만을 위해 존재한다.
 *
 * <p>제공자 콜백(/login/oauth2/code/{registrationId})은 프론트가 아닌 제공자↔백엔드 간에만
 * 오가는 내부 경로라 프론트/API 소비자가 알 필요가 없어 문서에서 제외한다.
 * 로그아웃은 로컬 로그인과 동일하게 {@code POST /member/logout}을 그대로 사용한다.</p>
 */
@Tag(name = "OAuth2 Login", description = "구글/카카오/네이버/애플 소셜 로그인")
@RestController
public class OAuth2AuthDocController {

    @Operation(summary = "OAuth2 로그인 시작",
            description = """
                    브라우저를 해당 소셜 로그인 제공자의 인증 화면으로 리다이렉트합니다. \
                    Swagger에서 직접 호출(Try it out)하는 용도가 아니라, 프론트에서 이 경로로 이동(location.href 등)시키는 용도입니다.

                    로그인이 완료되면 백엔드가 `refresh_token` httpOnly 쿠키를 세팅한 뒤 `oauth2.redirect-url`(프론트 주소)로 \
                    쿼리스트링 없이 리다이렉트합니다 — 리다이렉트 URL에 access 토큰은 실리지 않습니다. \
                    프론트는 이 콜백 페이지에서 `POST /api/v1/member/token/refresh`를 쿠키 포함(`credentials: include`)으로 호출해 \
                    `Authorization` 응답 헤더로 access 토큰을 받아 쓰면 됩니다.

                    **세션은 User-Agent로 판별한 OS(WEB/ANDROID/IOS) 단위로 구분됩니다** — 별도 헤더나 쿠키를 \
                    미리 심어둘 필요가 없습니다. 다만 이 경로는 브라우저 전체 페이지 이동이라 refresh는 항상 \
                    쿠키로만 내려가며, 같은 OS로 다른 로그인 방식(§로컬/앱 SDK)에 로그인해 둔 세션이 있었다면 \
                    이 로그인으로 덮어써집니다.
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "302", description = "제공자(google/kakao/naver/apple) 인증 화면으로 리다이렉트")
    })
    @GetMapping("/oauth2/authorization/{registrationId}")
    public ResponseEntity<Void> startOAuth2Login(
            @Parameter(description = "소셜 로그인 제공자", in = ParameterIn.PATH,
                    schema = @Schema(allowableValues = {"google", "kakao", "naver", "apple"}),
                    example = "google")
            @PathVariable String registrationId) {
        throw new IllegalStateException("OAuth2AuthorizationRequestRedirectFilter가 처리하므로 컨트롤러까지 도달하지 않습니다");
    }
}
