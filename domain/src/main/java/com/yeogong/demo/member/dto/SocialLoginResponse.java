package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "소셜 로그인 처리 결과")
public record SocialLoginResponse(

        @Schema(description = "백엔드가 발급한 access token — 웹은 여기 대신 Authorization 응답 헤더로 내려가므로 null")
        String accessToken,

        @Schema(description = "백엔드가 발급한 refresh token — 앱(Android/iOS) 전용, 웹은 refresh_token " +
                "쿠키로 대신 내려가므로 null (task.md 8번)")
        String refreshToken,

        @Schema(description = "로그인한 회원 정보")
        MemberResponse member
) {
}
