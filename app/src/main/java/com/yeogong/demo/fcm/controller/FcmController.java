package com.yeogong.demo.fcm.controller;

import com.yeogong.demo.fcm.dto.FcmTokenSaveRequest;
import com.yeogong.demo.fcm.dto.FcmTokenValidityResponse;
import com.yeogong.demo.fcm.service.FcmService;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.exception.RefreshTokenInvalidException;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Fcm", description = "FCM 토큰 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/fcm")
@RequiredArgsConstructor
public class FcmController {

    private final FcmService fcmService;
    private final DeviceTypeResolver deviceTypeResolver;
    private final RefreshCookieSupport refreshCookieSupport;

    @Operation(summary = "FCM 토큰 저장",
            description = "현재 로그인한 회원의 FCM 토큰을 저장합니다. 플랫폼(os)은 클라이언트가 보내지 않고 " +
                    "User-Agent로 서버가 직접 판별합니다. FCM 토큰은 이 기기/브라우저의 로그인 세션(refresh " +
                    "토큰)에 귀속됩니다 — 웹은 refresh_token 쿠키를, 앱(Android/iOS)은 body의 refreshToken을 " +
                    "함께 보내야 합니다. 같은 기기에서 로그인 계정이 바뀌면 이 토큰의 소유권도 새 계정으로 넘어갑니다.")
    @ApiResponse(responseCode = "200", description = "저장 성공")
    @ApiResponse(responseCode = "400", description = "refresh 토큰이 없음(웹: 쿠키 없음, 앱: body 없음)")
    @PostMapping("/token")
    public ResponseEntity<Void> saveToken(@RequestBody @Valid FcmTokenSaveRequest request, HttpServletRequest httpRequest) {
        DeviceType deviceType = deviceTypeResolver.resolve(httpRequest);
        String refreshToken = deviceType == DeviceType.WEB
                ? refreshCookieSupport.read(httpRequest)
                        .orElseThrow(() -> new RefreshTokenInvalidException("refresh_token 쿠키가 없습니다. 다시 로그인해주세요"))
                : extractFromBody(request);
        fcmService.saveFcmToken(request.token(), refreshToken, deviceType);
        return ResponseEntity.ok().build();
    }

    private String extractFromBody(FcmTokenSaveRequest request) {
        if (request.refreshToken() == null || request.refreshToken().isBlank()) {
            throw new RefreshTokenInvalidException("refreshToken이 필요합니다");
        }
        return request.refreshToken();
    }

    // 특정 회원과 무관하게 토큰 값 자체만으로 조회하는 API라 로그인이 필요 없다 — JwtAuthPathPolicy
    // .FREE_PASS_PATH/SecurityConfig.freePath에 "/api/fcm/token/valid"로 등록해 JWT 검증 자체를
    // 건너뛰게 해뒀다. 클래스 레벨의 @SecurityRequirement(bearerAuth)를 이 메서드에서만 빈 배열로
    // 덮어써서 Swagger 문서도 "인증 불필요"로 정확히 보이게 한다.
    @Operation(summary = "FCM 토큰 유효성 확인",
            description = "이 fcm 토큰이 현재 어떤 로그인 세션에 귀속되어 유효한지만 boolean으로 알려줍니다. " +
                    "로그인 여부와 무관하게 호출할 수 있습니다. 소유자(memberId)가 누구인지는 응답에 노출하지 않습니다.",
            security = {})
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @GetMapping("/token/valid")
    public ResponseEntity<FcmTokenValidityResponse> checkTokenValidity(@RequestParam String token) {
        boolean valid = fcmService.isFcmTokenValid(token);
        return ResponseEntity.ok(new FcmTokenValidityResponse(valid));
    }
}
