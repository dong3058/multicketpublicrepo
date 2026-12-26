package com.yeogong.demo.member.dto;

import com.yeogong.demo.member.domain.LoginType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Schema(description = "클라이언트가 provider SDK로 직접 로그인해 발급받은 토큰으로 백엔드 로그인을 요청")
public record SocialLoginRequest(

        @Schema(description = "로그인 제공자 (GOOGLE / KAKAO / NAVER / APPLE)", example = "GOOGLE")
        @NotNull
        LoginType provider,

        @Schema(description = """
                provider별로 담기는 값이 다르다(task.md 4번 표):
                - KAKAO/NAVER: SDK가 발급한 access_token 그대로
                - GOOGLE: Android SDK requestServerAuthCode(SERVER_CLIENT_ID, true)로 별도 발급받은 serverAuthCode
                  (accessToken이 아니다 — 서버가 /token으로 교환해 refresh_token까지 얻는다)
                - APPLE: 1회용 authorizationCode
                  (identityToken이 아니다 — 서버가 /auth/token으로 교환해 refresh_token까지 얻는다)
                """)
        @NotBlank
        String providerToken,

        @Schema(description = """
                KAKAO/NAVER 전용 — SDK가 access_token과 함께 내려준 refresh_token.
                - NAVER: 필수. 서버가 이 값을 갱신해 우리 앱에 발급된 토큰인지 확인한다(없으면 400)
                - KAKAO: 선택. 실어 보내면 서버가 저장한다
                GOOGLE/APPLE은 서버가 providerToken을
                교환해 refresh_token을 직접 얻으므로 이 필드가 무시된다.
                """)
        String providerRefreshToken
) {
}
