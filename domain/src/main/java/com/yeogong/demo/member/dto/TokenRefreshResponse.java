package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "앱(Android/iOS) 전용 access 재발급 응답 body — 웹은 Authorization 응답 헤더로 대신 내려간다")
public record TokenRefreshResponse(

        @Schema(description = "새로 발급된 access token")
        String accessToken
) {
}
