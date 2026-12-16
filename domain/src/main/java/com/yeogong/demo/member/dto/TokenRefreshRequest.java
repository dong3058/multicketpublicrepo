package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "앱(Android/iOS) 전용 access 재발급 요청 body — 웹은 refresh_token 쿠키를 쓰므로 body 없이 호출한다")
public record TokenRefreshRequest(

        @Schema(description = "로그인 시 발급받은 refresh token")
        String refreshToken
) {
}
