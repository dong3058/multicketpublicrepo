package com.yeogong.demo.fcm.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

// 플랫폼(os)은 클라이언트가 지정하지 않는다 — User-Agent로 서버가 직접 판별한다(FcmController).
// 예전 클라이언트가 아직 platform 필드를 같이 보내더라도 역직렬화가 깨지지 않도록 무시한다.
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "FCM 토큰 저장 요청")
public record FcmTokenSaveRequest(
        @NotBlank
        @Schema(description = "클라이언트에서 발급받은 FCM 토큰", example = "d1sVh2Ab...")
        String token,

        @Schema(description = "앱(Android/iOS) 전용 — 로그인 시 발급받은 refresh token. " +
                "이 토큰이 등록된 refresh 세션(기기)에 fcm 토큰을 붙이는 데 쓰인다. " +
                "웹은 refresh_token 쿠키를 쓰므로 보내지 않아도 된다.")
        String refreshToken
) {}
