package com.yeogong.demo.member.controller;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.member.dto.SocialLoginRequest;
import com.yeogong.demo.member.dto.SocialLoginResponse;
import com.yeogong.demo.member.service.SocialAuthService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.yeogong.demo.util.jwt.TokenEnum.TOKEN_PREFIX;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

/**
 * 클라이언트(Android/iOS/웹)가 provider SDK로 직접 로그인해 발급받은 토큰을 받아,
 * 검증 후 자체 access token을 발급하는 엔드포인트.
 *
 * <p>{@link com.yeogong.demo.member.controller.OAuth2AuthDocController}의 브라우저 리다이렉트 기반
 * oauth2Login 흐름과는 별개의 경로다 — 이쪽은 필터가 아니라 이 컨트롤러가 직접 요청을 처리한다.</p>
 */
@Tag(name = "OAuth2 Login", description = "구글/카카오/네이버/애플 소셜 로그인")
@RestController
@RequestMapping("/member/oauth2")
@RequiredArgsConstructor
public class SocialAuthController {

    private final SocialAuthService socialAuthService;
    private final DeviceTypeResolver deviceTypeResolver;
    private final RefreshCookieSupport refreshCookieSupport;

    @Operation(summary = "소셜 로그인 (클라이언트 SDK 토큰 검증)",
            description = """
                    클라이언트가 provider SDK(구글/카카오/네이버/애플)로 직접 로그인해 발급받은 토큰을 서버로 \
                    전달하면, provider에게 토큰 유효성을 조회한 뒤(회원이 없으면 자동 가입) 자체 access token을 \
                    발급합니다.

                    **`providerToken`에 담는 값은 provider마다 다릅니다** — 자세한 이유는 `SocialLoginRequest` \
                    스키마 설명 참고, 요약하면:

                    | provider | providerToken에 담는 값 |
                    |---|---|
                    | KAKAO | SDK가 발급한 access_token 그대로 |
                    | NAVER | SDK가 발급한 access_token 그대로 + `providerRefreshToken`에 refresh_token **필수** |
                    | GOOGLE | Android SDK `requestServerAuthCode(SERVER_CLIENT_ID, true)`로 **별도 발급받은** serverAuthCode (accessToken이 아님) |
                    | APPLE | 네이티브 SDK가 발급한 1회용 authorizationCode (identityToken이 아님) |

                    구글은 클라이언트가 순수 accessToken이 아니라 serverAuthCode를 보내도록 SDK 설정을 확인/수정해야 \
                    이 계약이 성립합니다 — 서버는 SDK가 실제로 무엇을 보냈는지 검증할 방법이 없습니다.

                    **웹/앱 응답 분기**: 웹/앱 여부는 User-Agent로 서버가 자동 판별합니다 — 웹은 access를 \
                    `Authorization` 헤더 + refresh를 `refresh_token` 쿠키로, 앱은 access·refresh 둘 다 \
                    응답 body로 내려줍니다.
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "로그인 성공(웹/앱 응답 형태는 위 설명 참고)",
                    content = @Content(schema = @Schema(implementation = SocialLoginResponse.class))),
            @ApiResponse(responseCode = "400", description = "구글/애플 인증 코드 교환 실패 — provider가 4xx로 거부함" +
                    "(코드가 이미 만료·재사용됐거나 잘못된 코드 등 우리 요청 자체의 문제). data에 provider가 내려준 " +
                    "원본 error 코드(예: invalid_grant)가 실린다 — `SocialTokenExchangeException`(task.md 4-2). " +
                    "네이버 로그인에 providerRefreshToken이 없는 경우도 400"),
            @ApiResponse(responseCode = "401", description = "동결(FROZEN) 계정 — 로그인 또는 비밀번호 재설정 실패로 동결된 계정입니다. " +
                    "인증 메일이 자동 발송되며 POST /mail/unFrozen으로 해제합니다(소셜 로그인 응답에는 코드 필드가 없고 메시지로만 구분)."),
            @ApiResponse(responseCode = "404", description = "provider 토큰(카카오/네이버/구글 userinfo) 검증 실패(다른 앱에 발급된 토큰 포함), " +
                    "provider가 이메일을 안 줌, 이미 다른 로그인 방식(LOCAL, 다른 소셜 제공자)으로 가입된 이메일 등 — `NonMemberException`"),
            @ApiResponse(responseCode = "502", description = "구글/애플 인증 코드 교환 실패 — provider가 5xx를 주거나 " +
                    "응답 자체를 읽을 수 없음(provider 쪽 문제). data에 provider가 내려준 원본 error 코드가 있으면 " +
                    "실린다 — `SocialTokenExchangeException`(task.md 4-2)")
    })
    @PostMapping("/login")
    public ResponseEntity<SocialLoginResponse> login(@RequestBody @Valid SocialLoginRequest request,
                                                       HttpServletRequest httpRequest,
                                                       HttpServletResponse httpResponse) {
        DeviceType deviceType = deviceTypeResolver.resolve(httpRequest);
        SocialLoginResponse result = socialAuthService.login(request);

        if (deviceType != DeviceType.WEB) {
            return ResponseEntity.ok(result);
        }
        httpResponse.setHeader(AUTHORIZATION, TOKEN_PREFIX.getValue() + result.accessToken());
        refreshCookieSupport.attach(httpResponse, result.refreshToken());
        return ResponseEntity.ok(new SocialLoginResponse(null, null, result.member()));
    }
}
