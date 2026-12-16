package com.yeogong.demo.fcm.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "FCM 토큰 유효성 확인 응답")
public record FcmTokenValidityResponse(
        @Schema(description = "이 토큰이 현재 어떤 로그인 세션에 귀속되어 유효한지 여부", example = "true")
        boolean valid
) {}
